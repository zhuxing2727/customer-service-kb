package com.zhuxing.cskb.conversation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.conversation.api.*;
import com.zhuxing.cskb.conversation.application.gateway.*;
import com.zhuxing.cskb.conversation.application.service.ConversationApplicationService;
import com.zhuxing.cskb.conversation.domain.model.ConversationModels;
import com.zhuxing.cskb.conversation.domain.model.TurnStatus;
import com.zhuxing.cskb.conversation.domain.policy.*;
import com.zhuxing.cskb.conversation.domain.repository.ConversationRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

abstract class ConversationScenario {
    final ResourceId tenant = id("1"), member = id("2"), session = id("10"), turn = id("20");
    final Instant time = Instant.parse("2026-12-07T00:00:00Z");
    final ExecutionContext context =
            new ExecutionContext(
                    new RequestContext(
                            "request-1",
                            "1".repeat(32),
                            "2".repeat(16),
                            RequestContext.Origin.HTTP),
                    new TenantContext(tenant, member));
    ConversationRepository repository;
    ConversationKnowledgeGateway knowledge;
    ConversationExecutionGateway execution;
    AiGenerationGateway ai;
    RetrievalGateway retrieval;
    ConversationApplicationService service;
    final AtomicReference<TurnStatus> state = new AtomicReference<>(TurnStatus.CREATED);
    final AtomicReference<List<ConversationModels.Source>> stored =
            new AtomicReference<>(List.of());
    final AtomicReference<String> content = new AtomicReference<>("");
    final AtomicReference<String> snapshot = new AtomicReference<>();
    final AtomicReference<String> contentStatus = new AtomicReference<>("PARTIAL");

    static ResourceId id(String s) {
        return new ResourceId(s);
    }

    ConversationModels.Turn current() {
        return new ConversationModels.Turn(
                turn,
                tenant,
                session,
                member,
                1,
                "same-key",
                "a".repeat(64),
                state.get(),
                null,
                "g1",
                1,
                time,
                time,
                snapshot.get());
    }

    ConversationModels.Session currentSession() {
        return new ConversationModels.Session(
                session, tenant, member, "test", List.of(id("100")), turn, 2, 2, "ACTIVE", time);
    }

    ConversationSource source(String chunk) {
        String text = "Approved fact " + chunk;
        return new ConversationSource(
                id("100"),
                id(chunk),
                id("300"),
                id("400"),
                id(chunk),
                id("600"),
                "g1",
                EvidencePolicy.hash(text),
                1,
                text,
                "Manual",
                new ConversationApi.Location(null, null, "Heading", 0, 20),
                20);
    }

    @BeforeEach
    void setup() {
        repository = mock(ConversationRepository.class);
        knowledge = mock(ConversationKnowledgeGateway.class);
        execution = mock(ConversationExecutionGateway.class);
        ai = mock(AiGenerationGateway.class);
        retrieval = mock(RetrievalGateway.class);
        when(repository.session(eq(tenant), eq(member), eq(session), anyBoolean()))
                .thenAnswer(i -> currentSession());
        when(repository.sessionForControl(eq(tenant), eq(session), anyBoolean()))
                .thenAnswer(i -> currentSession());
        when(repository.release(tenant, session, turn)).thenReturn(true);
        when(repository.turn(eq(tenant), eq(turn), anyBoolean())).thenAnswer(i -> current());
        when(repository.assistant(tenant, turn))
                .thenAnswer(
                        i ->
                                new ConversationModels.Message(
                                        id("31"),
                                        tenant,
                                        session,
                                        turn,
                                        "ASSISTANT",
                                        2,
                                        content.get(),
                                        contentStatus.get(),
                                        time));
        when(repository.turnMessages(tenant, turn))
                .thenReturn(
                        List.of(
                                new ConversationModels.Message(
                                        id("30"),
                                        tenant,
                                        session,
                                        turn,
                                        "USER",
                                        1,
                                        "Question",
                                        "FINAL",
                                        time)));
        when(repository.sources(tenant, turn)).thenAnswer(i -> stored.get());
        when(repository.transition(eq(tenant), eq(turn), any(), any(), any(), any(), any()))
                .thenAnswer(
                        i -> {
                            TurnStatus expected = i.getArgument(2);
                            TurnStatus next = i.getArgument(3);
                            return state.compareAndSet(expected, next);
                        });
        doAnswer(
                        i -> {
                            content.set(i.getArgument(2));
                            contentStatus.set(i.getArgument(4));
                            return null;
                        })
                .when(repository)
                .checkpoint(eq(tenant), eq(turn), anyString(), anyBoolean(), anyString());
        doAnswer(
                        i -> {
                            stored.set(i.getArgument(2));
                            snapshot.set(i.getArgument(3));
                            return null;
                        })
                .when(repository)
                .saveSources(eq(tenant), eq(turn), anyList(), anyString());
        when(knowledge.snapshot(eq(context), anyList()))
                .thenReturn(
                        new ConversationKnowledgeGateway.Snapshot(1, "g1", "b".repeat(64), true));
        when(knowledge.recheck(eq(context), anyList(), anyBoolean())).thenReturn(true);
        var sources = List.of(source("500"), source("501"));
        when(knowledge.approve(eq(context), anyList(), eq("g1"), anyList())).thenReturn(sources);
        when(retrieval.search(eq(context), any()))
                .thenReturn(
                        sources.stream()
                                .map(
                                        s ->
                                                new RetrievalGateway.Candidate(
                                                        s.chunkId(),
                                                        s.manifestId(),
                                                        s.indexBuildId(),
                                                        s.versionId(),
                                                        1))
                                .toList());
        when(execution.pinnedPlan(context, turn))
                .thenReturn(
                        new ConversationExecutionGateway.Plan(
                                id("700"),
                                1,
                                "c".repeat(64),
                                "rag-v1",
                                2000,
                                BigDecimal.ZERO,
                                "USD"));
        when(execution.prepareDispatch(context, turn)).thenReturn("call-000001");
        when(execution.watch(eq(context), eq(turn), any(), any())).thenReturn(() -> {});
        var stream = mock(AiGenerationGateway.Stream.class);
        doAnswer(
                        i -> {
                            java.util.function.Consumer<AiGenerationGateway.Frame> sink =
                                    i.getArgument(0);
                            sink.accept(
                                    new AiGenerationGateway.Frame(
                                            "delta", 1, "A fact [1]", null, null, false));
                            sink.accept(
                                    new AiGenerationGateway.Frame(
                                            "end", 0, null, null, "STOP", false));
                            return null;
                        })
                .when(stream)
                .read(any());
        when(ai.open(eq(context), anyString(), any())).thenReturn(stream);
        var manager =
                new PlatformTransactionManager() {
                    @Override
                    public TransactionStatus getTransaction(TransactionDefinition d) {
                        return new SimpleTransactionStatus();
                    }

                    @Override
                    public void commit(TransactionStatus s) {}

                    @Override
                    public void rollback(TransactionStatus s) {}
                };
        configure(manager);
    }

    void configure(PlatformTransactionManager manager) {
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
                        Clock.fixed(time, ZoneOffset.UTC));
    }
}
