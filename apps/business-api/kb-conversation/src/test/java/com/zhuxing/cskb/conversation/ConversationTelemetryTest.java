package com.zhuxing.cskb.conversation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.conversation.api.StreamClosedException;
import com.zhuxing.cskb.conversation.application.gateway.*;
import com.zhuxing.cskb.conversation.application.service.ConversationApplicationService;
import com.zhuxing.cskb.conversation.domain.model.TurnStatus;
import com.zhuxing.cskb.conversation.domain.policy.TerminalReleasePolicy;
import com.zhuxing.cskb.conversation.domain.policy.TurnPolicy;
import java.time.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.junit.jupiter.api.*;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

class ConversationTelemetryTest extends ConversationScenario {
    private ConversationTelemetry telemetry;
    private final AtomicReference<Instant> observedTime = new AtomicReference<>();
    private final AtomicInteger terminalCommits = new AtomicInteger();

    @BeforeEach
    void configureTelemetry() {
        telemetry = mock(ConversationTelemetry.class);
        observedTime.set(time);
        instrument(manager(status -> false, () -> {}));
    }

    @Test
    void successIsObservedAfterOuterCommitAndBeforeDone() {
        instrument(manager(status -> false, () -> verifyNoInteractions(telemetry)));
        doAnswer(
                        call -> {
                            assertEquals(1, terminalCommits.get());
                            return null;
                        })
                .when(telemetry)
                .terminalCommitted(any(), anyBoolean(), anyBoolean());
        service.generate(
                context,
                turn,
                event -> {
                    if (event.event().equals("done")) {
                        verify(telemetry)
                                .terminalCommitted(
                                        ConversationTelemetry.Outcome.SUCCESS, true, true);
                    } else if (!event.event().equals("citation")) {
                        verifyNoInteractions(telemetry);
                    }
                });
        assertEquals(TurnStatus.COMPLETED, state.get());
        verifyNoMoreInteractions(telemetry);
    }

    @Test
    void exactlyFiveSecondsCountsAsTimely() {
        service.generate(
                context,
                turn,
                event -> {
                    if (event.event().equals("answer_delta")) {
                        observedTime.set(time.plusSeconds(5));
                    }
                });
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.SUCCESS, true, true);
    }

    @Test
    void sinkBackpressurePastFiveSecondsIsNotTimely() {
        service.generate(
                context,
                turn,
                event -> {
                    if (event.event().equals("answer_delta")) {
                        observedTime.set(time.plusMillis(5001));
                    }
                });
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.SUCCESS, true, false);
    }

    @Test
    void whitespaceAndStatusesDoNotCountAsEffectiveText() {
        stream(
                consumer -> {
                    observedTime.set(time.plusSeconds(1));
                    consumer.accept(frame("delta", 1, " \n"));
                    observedTime.set(time.plusMillis(5001));
                    consumer.accept(frame("delta", 2, "A fact [1]"));
                    consumer.accept(frame("end", 0, null));
                });
        service.generate(context, turn, event -> {});
        assertEquals(TurnStatus.COMPLETED, state.get());
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.SUCCESS, true, false);
    }

    @Test
    void firstEffectiveTimeIsPreservedWhenLaterChunksAreSlow() {
        stream(
                consumer -> {
                    observedTime.set(time.plusSeconds(4));
                    consumer.accept(frame("delta", 1, "A fact "));
                    observedTime.set(time.plusSeconds(8));
                    consumer.accept(frame("delta", 2, "[1]"));
                    consumer.accept(frame("end", 0, null));
                });
        service.generate(context, turn, event -> {});
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.SUCCESS, true, true);
    }

    @Test
    void refusalHasNoAnswerableOrLatencySample() {
        when(knowledge.snapshot(eq(context), anyList()))
                .thenReturn(
                        new ConversationKnowledgeGateway.Snapshot(1, "g1", "b".repeat(64), false));
        service.generate(context, turn, event -> {});
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.REFUSED, false, false);
        verifyNoMoreInteractions(telemetry);
    }

    @Test
    void retrievalFailureHasNoAnswerableOrLatencySample() {
        when(retrieval.search(any(), any()))
                .thenThrow(new BusinessException(ErrorCode.SEARCH_UPSTREAM_ERROR));
        service.generate(context, turn, event -> {});
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.FAILURE, false, false);
    }

    @Test
    void partialAnswerFailureDoesNotIncrementSuccessfulLatencyCounters() {
        stream(
                consumer -> {
                    consumer.accept(frame("delta", 1, "A fact [1]"));
                    throw new BusinessException(ErrorCode.MODEL_UPSTREAM_ERROR);
                });
        service.generate(context, turn, event -> {});
        assertEquals(TurnStatus.FAILED_PARTIAL, state.get());
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.FAILURE, false, false);
    }

    @Test
    void cancellationCountsOnlyTheTerminalWinner() {
        state.set(TurnStatus.GENERATING);
        service.cancelForRetention(context, turn);
        service.cancelForRetention(context, turn);
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.CANCELLED, false, false);
        verifyNoMoreInteractions(telemetry);
    }

    @Test
    void disconnectedSinkCountsCancellationWithoutLatencySample() {
        service.generate(
                context,
                turn,
                event -> {
                    if (event.event().equals("answer_delta")) throw new StreamClosedException();
                });
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.CANCELLED, false, false);
    }

    @Test
    void watchdogInterruptIsDistinctAndRecordedOnce() {
        when(repository.expired(tenant, time, 10)).thenReturn(List.of(current()));
        var job = new ExecutionContext(context.request(), new TenantContext(tenant, null));
        assertEquals(1, service.interruptExpired(job, time, 10));
        assertEquals(0, service.interruptExpired(job, time, 10));
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.INTERRUPT, false, false);
        verifyNoMoreInteractions(telemetry);
    }

    @Test
    void failedTerminalCommitDoesNotPublishCancellation() {
        state.set(TurnStatus.GENERATING);
        instrument(manager(status -> status == TurnStatus.CANCELLED, () -> {}));
        assertThrows(
                TransactionSystemException.class, () -> service.cancelForRetention(context, turn));
        assertEquals(TurnStatus.GENERATING, state.get());
        verifyNoInteractions(telemetry);
    }

    @Test
    void failedOuterSuccessCommitDoesNotPublishSuccessOrDone() {
        instrument(manager(status -> status == TurnStatus.COMPLETED, () -> {}));
        var events = new java.util.ArrayList<String>();
        service.generate(context, turn, event -> events.add(event.event()));
        assertFalse(events.contains("done"));
        assertEquals(TurnStatus.FAILED_PARTIAL, state.get());
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.FAILURE, false, false);
        verifyNoMoreInteractions(telemetry);
    }

    @Test
    @Timeout(10)
    void competingTerminalCasEmitsOnlyOneCommittedObservation() throws Exception {
        state.set(TurnStatus.GENERATING);
        var barrier = new CyclicBarrier(2);
        when(repository.transition(
                        eq(tenant),
                        eq(turn),
                        eq(TurnStatus.GENERATING),
                        eq(TurnStatus.CANCELLED),
                        any(),
                        any(),
                        any()))
                .thenAnswer(
                        call -> {
                            barrier.await(5, TimeUnit.SECONDS);
                            return state.compareAndSet(TurnStatus.GENERATING, TurnStatus.CANCELLED);
                        });
        try (var workers = Executors.newFixedThreadPool(2)) {
            var futures =
                    List.of(
                            workers.submit(() -> service.cancelForRetention(context, turn)),
                            workers.submit(() -> service.cancelForRetention(context, turn)));
            int winners = 0;
            for (var future : futures) {
                try {
                    future.get(6, TimeUnit.SECONDS);
                    winners++;
                } catch (ExecutionException lost) {
                    assertInstanceOf(BusinessException.class, lost.getCause());
                }
            }
            assertEquals(1, winners);
        }
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.CANCELLED, false, false);
        verifyNoMoreInteractions(telemetry);
    }

    @Test
    void exporterFailureDoesNotChangeCommittedSuccess() {
        doThrow(new IllegalStateException("EXPORTER_UNAVAILABLE"))
                .when(telemetry)
                .terminalCommitted(any(), anyBoolean(), anyBoolean());
        var events = new java.util.ArrayList<String>();
        service.generate(context, turn, event -> events.add(event.event()));
        assertEquals(TurnStatus.COMPLETED, state.get());
        assertEquals("done", events.getLast());
        verify(telemetry).terminalCommitted(ConversationTelemetry.Outcome.SUCCESS, true, true);
    }

    private AiGenerationGateway.Frame frame(String event, int sequence, String text) {
        return new AiGenerationGateway.Frame(
                event, sequence, text, null, event.equals("end") ? "STOP" : null, false);
    }

    private void stream(Consumer<Consumer<AiGenerationGateway.Frame>> frames) {
        var stream = mock(AiGenerationGateway.Stream.class);
        doAnswer(
                        call -> {
                            frames.accept(call.getArgument(0));
                            return null;
                        })
                .when(stream)
                .read(any());
        when(ai.open(eq(context), anyString(), any())).thenReturn(stream);
    }

    private void instrument(PlatformTransactionManager manager) {
        Clock clock =
                new Clock() {
                    public ZoneId getZone() {
                        return ZoneOffset.UTC;
                    }

                    public Clock withZone(ZoneId zone) {
                        return this;
                    }

                    public Instant instant() {
                        return observedTime.get();
                    }
                };
        service =
                new ConversationApplicationService(
                        repository,
                        knowledge,
                        execution,
                        mock(ConversationIdempotencyGateway.class),
                        mock(ConversationDeletionGateway.class),
                        mock(ConversationCursorGateway.class),
                        retrieval,
                        ai,
                        new TransactionTemplate(manager),
                        new TerminalReleasePolicy(),
                        mock(IdGenerator.class),
                        clock,
                        telemetry);
    }

    private PlatformTransactionManager manager(Predicate<TurnStatus> fail, Runnable beforeCommit) {
        var manager =
                new AbstractPlatformTransactionManager() {
                    private final ThreadLocal<Fixture> holder = new ThreadLocal<>();

                    protected Object doGetTransaction() {
                        var tx = holder.get();
                        if (tx == null) {
                            tx = new Fixture();
                            holder.set(tx);
                        }
                        return tx;
                    }

                    protected boolean isExistingTransaction(Object transaction) {
                        return ((Fixture) transaction).active;
                    }

                    protected void doBegin(Object transaction, TransactionDefinition definition) {
                        var tx = (Fixture) transaction;
                        tx.active = true;
                        tx.before = state.get();
                    }

                    protected void doCommit(DefaultTransactionStatus status) {
                        if (TurnPolicy.terminal(state.get())) {
                            beforeCommit.run();
                            if (fail.test(state.get()))
                                throw new TransactionSystemException("COMMIT_FAILED");
                            terminalCommits.incrementAndGet();
                        }
                    }

                    protected void doRollback(DefaultTransactionStatus status) {
                        state.set(((Fixture) status.getTransaction()).before);
                    }

                    protected void doCleanupAfterCompletion(Object transaction) {
                        holder.remove();
                    }
                };
        manager.setRollbackOnCommitFailure(true);
        return manager;
    }

    private static class Fixture {
        boolean active;
        TurnStatus before;
    }
}
