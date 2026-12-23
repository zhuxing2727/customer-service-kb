package com.zhuxing.cskb.conversation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.conversation.api.*;
import com.zhuxing.cskb.conversation.domain.model.TurnStatus;
import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Explicit H7 acceptance; excluded by the default Surefire test-name convention. */
class LearnerConversationAcceptanceIT extends ConversationScenario {
    @Test
    void terminalCasWinnerReleasesExactlyOnceAndRepeatedCancellationCannotReleaseAgain() {
        state.set(TurnStatus.GENERATING);
        when(repository.release(tenant, session, turn)).thenReturn(true);
        service.cancelForRetention(context, turn);
        service.cancelForRetention(context, turn);
        assertEquals(TurnStatus.CANCELLED, state.get());
        verify(repository, times(1)).release(tenant, session, turn);
        verify(execution, times(1)).releaseLease(context, turn);
        verify(repository, times(1))
                .transition(
                        eq(tenant),
                        eq(turn),
                        eq(TurnStatus.GENERATING),
                        eq(TurnStatus.CANCELLED),
                        any(),
                        any(),
                        any());
    }

    @Test
    @Timeout(10)
    void competingTerminalTransitionsOnlyAllowTheCasWinnerToRelease() throws Exception {
        state.set(TurnStatus.GENERATING);
        var barrier = new CyclicBarrier(2);
        when(repository.release(tenant, session, turn)).thenReturn(true);
        when(repository.transition(
                        eq(tenant),
                        eq(turn),
                        eq(TurnStatus.GENERATING),
                        eq(TurnStatus.CANCELLED),
                        any(),
                        any(),
                        any()))
                .thenAnswer(
                        invocation -> {
                            barrier.await(5, TimeUnit.SECONDS);
                            return state.compareAndSet(TurnStatus.GENERATING, TurnStatus.CANCELLED);
                        });
        try (var workers = Executors.newFixedThreadPool(2)) {
            var futures =
                    java.util.List.of(
                            workers.submit(() -> service.cancelForRetention(context, turn)),
                            workers.submit(() -> service.cancelForRetention(context, turn)));
            int winners = 0;
            for (var future : futures) {
                try {
                    future.get(6, TimeUnit.SECONDS);
                    winners++;
                } catch (ExecutionException lost) {
                    assertInstanceOf(BusinessException.class, lost.getCause());
                    assertEquals(
                            ErrorCode.VERSION_CONFLICT,
                            ((BusinessException) lost.getCause()).code());
                }
            }
            assertEquals(1, winners);
        }
        verify(repository, times(1)).release(tenant, session, turn);
        verify(execution, times(1)).releaseLease(context, turn);
    }

    @Test
    void expiredTokenCannotReleaseReplacementLeaseOrLaterActiveTurn() {
        state.set(TurnStatus.GENERATING);
        var original = currentSession();
        when(repository.sessionForControl(tenant, session, true))
                .thenReturn(
                        new com.zhuxing.cskb.conversation.domain.model.ConversationModels.Session(
                                original.id(),
                                tenant,
                                member,
                                original.title(),
                                original.kbIds(),
                                id("21"),
                                4,
                                3,
                                "ACTIVE",
                                time));
        doThrow(new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE))
                .when(execution)
                .checkAndRenew(context, turn);
        service.cancelForRetention(context, turn);
        assertEquals(TurnStatus.CANCELLED, state.get());
        verify(repository, never()).release(any(), any(), any());
        verify(execution, never()).releaseLease(any(), any());
    }

    @Test
    void expiredTokenCannotReleaseEvenWhenTheSessionStillNamesTheOldTurn() {
        state.set(TurnStatus.GENERATING);
        doThrow(new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE))
                .when(execution)
                .checkAndRenew(context, turn);
        service.cancelForRetention(context, turn);
        verify(repository, never()).release(any(), any(), any());
        verify(execution, never()).releaseLease(any(), any());
    }

    @Test
    void laterActiveTurnCannotBeClearedEvenWhenTheOldLeaseIsStillValid() {
        state.set(TurnStatus.GENERATING);
        var original = currentSession();
        when(repository.sessionForControl(tenant, session, true))
                .thenReturn(
                        new com.zhuxing.cskb.conversation.domain.model.ConversationModels.Session(
                                original.id(),
                                tenant,
                                member,
                                original.title(),
                                original.kbIds(),
                                id("21"),
                                4,
                                3,
                                "ACTIVE",
                                time));
        service.cancelForRetention(context, turn);
        verify(repository, never()).release(any(), any(), any());
        verify(execution, never()).releaseLease(any(), any());
    }

    @Test
    void successfulCommitPrecedesDone() {
        var committed = new AtomicBoolean();
        configure(manager(committed, false));
        when(repository.release(tenant, session, turn)).thenReturn(true);
        var events = new ArrayList<ConversationApi.Event>();
        service.generate(
                context,
                turn,
                event -> {
                    if ("done".equals(event.event()))
                        assertTrue(committed.get(), "done preceded terminal commit");
                    events.add(event);
                });
        assertTrue(committed.get());
        assertTrue(events.stream().anyMatch(e -> "done".equals(e.event())));
    }

    @Test
    void terminalCommitFailureNeverEmitsDone() {
        var attempted = new AtomicBoolean();
        configure(manager(attempted, true));
        when(repository.release(tenant, session, turn)).thenReturn(true);
        var events = new ArrayList<ConversationApi.Event>();
        service.generate(context, turn, events::add);
        assertTrue(attempted.get(), "terminal commit was never attempted");
        assertTrue(events.stream().noneMatch(e -> "done".equals(e.event())));
        assertTrue(events.stream().anyMatch(e -> "error".equals(e.event())));
    }

    private PlatformTransactionManager manager(AtomicBoolean terminalCommit, boolean fail) {
        var holder = new ThreadLocal<FixtureTransaction>();
        var manager =
                new AbstractPlatformTransactionManager() {
                    protected Object doGetTransaction() {
                        var transaction = holder.get();
                        if (transaction == null) {
                            transaction = new FixtureTransaction();
                            holder.set(transaction);
                        }
                        return transaction;
                    }

                    protected boolean isExistingTransaction(Object transaction) {
                        return ((FixtureTransaction) transaction).active;
                    }

                    protected void doBegin(Object transaction, TransactionDefinition definition) {
                        var tx = (FixtureTransaction) transaction;
                        tx.active = true;
                        tx.before = state.get();
                    }

                    protected void doCommit(DefaultTransactionStatus status) {
                        if (state.get() == TurnStatus.COMPLETED) {
                            terminalCommit.set(true);
                            if (fail) throw new TransactionSystemException("H7_COMMIT_FAILURE");
                        }
                    }

                    protected void doRollback(DefaultTransactionStatus status) {
                        state.set(((FixtureTransaction) status.getTransaction()).before);
                    }

                    protected void doCleanupAfterCompletion(Object transaction) {
                        holder.remove();
                    }
                };
        manager.setRollbackOnCommitFailure(true);
        return manager;
    }

    private static final class FixtureTransaction {
        boolean active;
        TurnStatus before;
    }
}
