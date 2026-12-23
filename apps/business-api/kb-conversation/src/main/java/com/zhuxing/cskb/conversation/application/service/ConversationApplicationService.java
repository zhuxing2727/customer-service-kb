package com.zhuxing.cskb.conversation.application.service;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.ConversationApi;
import com.zhuxing.cskb.conversation.api.ConversationSource;
import com.zhuxing.cskb.conversation.api.StreamClosedException;
import com.zhuxing.cskb.conversation.api.StreamEvents;
import com.zhuxing.cskb.conversation.application.gateway.*;
import com.zhuxing.cskb.conversation.domain.model.ConversationModels;
import com.zhuxing.cskb.conversation.domain.model.ConversationModels.Source;
import com.zhuxing.cskb.conversation.domain.model.TurnStatus;
import com.zhuxing.cskb.conversation.domain.policy.*;
import com.zhuxing.cskb.conversation.domain.repository.ConversationRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Every transaction ends before retrieval, upstream streaming or client output begins. */
public final class ConversationApplicationService
        implements ConversationApi, com.zhuxing.cskb.conversation.api.ConversationModelCalls {
    private final ConversationRepository repository;
    private final ConversationKnowledgeGateway knowledge;
    private final ConversationExecutionGateway execution;
    private final ConversationIdempotencyGateway idempotency;
    private final ConversationDeletionGateway deletions;
    private final ConversationCursorGateway cursors;
    private final RetrievalGateway retrieval;
    private final AiGenerationGateway ai;
    private final TransactionOperations transactions;
    private final TerminalReleasePolicy releasePolicy;
    private final IdGenerator ids;
    private final Clock clock;
    private final ConversationTelemetry telemetry;

    public ConversationApplicationService(
            ConversationRepository repository,
            ConversationKnowledgeGateway knowledge,
            ConversationExecutionGateway execution,
            ConversationIdempotencyGateway idempotency,
            ConversationDeletionGateway deletions,
            ConversationCursorGateway cursors,
            RetrievalGateway retrieval,
            AiGenerationGateway ai,
            TransactionOperations transactions,
            TerminalReleasePolicy releasePolicy,
            IdGenerator ids,
            Clock clock) {
        this(
                repository,
                knowledge,
                execution,
                idempotency,
                deletions,
                cursors,
                retrieval,
                ai,
                transactions,
                releasePolicy,
                ids,
                clock,
                (outcome, answerable, withinFiveSeconds) -> {});
    }

    public ConversationApplicationService(
            ConversationRepository repository,
            ConversationKnowledgeGateway knowledge,
            ConversationExecutionGateway execution,
            ConversationIdempotencyGateway idempotency,
            ConversationDeletionGateway deletions,
            ConversationCursorGateway cursors,
            RetrievalGateway retrieval,
            AiGenerationGateway ai,
            TransactionOperations transactions,
            TerminalReleasePolicy releasePolicy,
            IdGenerator ids,
            Clock clock,
            ConversationTelemetry telemetry) {
        this.repository = repository;
        this.knowledge = knowledge;
        this.execution = execution;
        this.idempotency = idempotency;
        this.deletions = deletions;
        this.cursors = cursors;
        this.retrieval = retrieval;
        this.ai = ai;
        this.transactions = transactions;
        this.releasePolicy = releasePolicy;
        this.ids = ids;
        this.clock = clock;
        this.telemetry = Objects.requireNonNull(telemetry);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static ResourceId tenant(ExecutionContext c) {
        return c.tenant().tenantId();
    }

    private static ResourceId member(ExecutionContext c) {
        if (c.tenant() == null || c.tenant().memberId() == null)
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        return c.tenant().memberId();
    }

    private void verify(ExecutionContext c) {
        member(c);
        knowledge.verifyMember(c);
    }

    private static BusinessException unavailable() {
        return new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
    }

    private static void require(boolean valid, ErrorCode code) {
        if (!valid) throw new BusinessException(code);
    }

    private static String bounded(String text, int length, boolean emptyAllowed) {
        require(
                text != null
                        && (emptyAllowed || !text.isBlank())
                        && text.codePointCount(0, text.length()) <= length
                        && text.codePoints().noneMatch(cp -> cp < 32 && cp != 10 && cp != 9),
                ErrorCode.VALIDATION_ERROR);
        return text;
    }

    private ConversationModels.Session owned(
            ExecutionContext c, ResourceId sessionId, boolean lock) {
        var session = repository.session(tenant(c), member(c), sessionId, lock);
        if (session == null) throw unavailable();
        return session;
    }

    private ConversationModels.Turn ownedTurn(ExecutionContext c, ResourceId turnId) {
        var turn = repository.turn(tenant(c), turnId, false);
        if (turn == null) throw unavailable();
        owned(c, turn.sessionId(), false);
        return turn;
    }

    private static Session sessionDto(ConversationModels.Session s) {
        return new Session(s.id(), s.title(), s.kbIds(), s.activeTurnId(), s.rowVersion());
    }

    @Override
    public Session createSession(ExecutionContext c, CreateSession command) {
        verify(c);
        require(
                command != null
                        && command.kbIds() != null
                        && !command.kbIds().isEmpty()
                        && command.kbIds().size() <= 5
                        && !command.kbIds().contains(null)
                        && new HashSet<>(command.kbIds()).size() == command.kbIds().size(),
                ErrorCode.VALIDATION_ERROR);
        String title = bounded(command.title() == null ? "新会话" : command.title(), 255, true);
        var kbIds =
                command.kbIds().stream().sorted(Comparator.comparing(ResourceId::value)).toList();
        return transactions.execute(
                status -> {
                    knowledge.snapshot(c, kbIds);
                    var session =
                            new ConversationModels.Session(
                                    ids.next(),
                                    tenant(c),
                                    member(c),
                                    title,
                                    kbIds,
                                    null,
                                    0,
                                    1,
                                    "ACTIVE",
                                    now());
                    repository.createSession(session);
                    return sessionDto(session);
                });
    }

    @Override
    public Page<Session> sessions(ExecutionContext c, String cursor) {
        verify(c);
        String route = "conversation:sessions";
        var window = cursors.decode(c, route, cursor);
        var rows = repository.sessions(tenant(c), member(c), window, 21);
        var page = rows.subList(0, Math.min(rows.size(), 20));
        String next =
                rows.size() > 20
                        ? cursors.encode(
                                c, route, window, page.getLast().createdAt(), page.getLast().id())
                        : null;
        return new Page<>(
                page.stream().map(ConversationApplicationService::sessionDto).toList(), next);
    }

    @Override
    public Session session(ExecutionContext c, ResourceId sessionId) {
        verify(c);
        return sessionDto(owned(c, sessionId, false));
    }

    @Override
    public Session renameSession(ExecutionContext c, ResourceId sessionId, RenameSession command) {
        verify(c);
        bounded(command.title(), 255, true);
        require(command.rowVersion() >= 1, ErrorCode.VALIDATION_ERROR);
        return transactions.execute(
                status -> {
                    owned(c, sessionId, true);
                    require(
                            repository.rename(
                                    tenant(c), sessionId, command.title(), command.rowVersion()),
                            ErrorCode.VERSION_CONFLICT);
                    return sessionDto(owned(c, sessionId, false));
                });
    }

    @Override
    public DeletionAccepted deleteSession(ExecutionContext c, ResourceId sessionId) {
        verify(c);
        return transactions.execute(
                status -> {
                    var session = owned(c, sessionId, true);
                    if (session.activeTurnId() != null)
                        finish(
                                c,
                                session.activeTurnId(),
                                TurnStatus.CANCELLED,
                                "CHAT_DELETED",
                                null);
                    repository.markDeleting(tenant(c), sessionId);
                    ResourceId requestId = deletions.accept(c, sessionId);
                    return new DeletionAccepted(
                            requestId, "ACCEPTED", "/api/v1/deletion-requests/" + requestId);
                });
    }

    @Override
    public Started start(ExecutionContext c, ResourceId sessionId, String key, CreateTurn command) {
        verify(c);
        require(key != null && key.matches("[!-~]{1,128}"), ErrorCode.VALIDATION_ERROR);
        bounded(command.question(), 2000, false);
        AtomicBoolean created = new AtomicBoolean();
        ResourceId id =
                idempotency.execute(
                        c,
                        sessionId,
                        key,
                        command,
                        () ->
                                transactions.execute(
                                        status -> {
                                            var session = owned(c, sessionId, true);
                                            require(
                                                    "ACTIVE".equals(session.status()),
                                                    ErrorCode.RESOURCE_UNAVAILABLE);
                                            var snapshot = knowledge.snapshot(c, session.kbIds());
                                            require(
                                                    session.activeTurnId() == null,
                                                    ErrorCode.TURN_IN_PROGRESS);
                                            if (command.retryOfTurnId() != null) {
                                                var previous =
                                                        ownedTurn(c, command.retryOfTurnId());
                                                require(
                                                        previous.sessionId().equals(sessionId)
                                                                && TurnPolicy.terminal(
                                                                        previous.status()),
                                                        ErrorCode.VALIDATION_ERROR);
                                            }
                                            require(
                                                    repository.byKey(tenant(c), sessionId, key)
                                                            == null,
                                                    ErrorCode.IDEMPOTENCY_CONFLICT);
                                            var plan = execution.plan(c);
                                            Instant time = now();
                                            var turnId = ids.next();
                                            var turn =
                                                    new ConversationModels.Turn(
                                                            turnId,
                                                            tenant(c),
                                                            sessionId,
                                                            member(c),
                                                            repository.nextTurnNo(
                                                                    tenant(c), sessionId),
                                                            key,
                                                            idempotency.requestHash(command),
                                                            TurnStatus.CREATED,
                                                            null,
                                                            snapshot.generation(),
                                                            snapshot.authzEpoch(),
                                                            time,
                                                            time,
                                                            null);
                                            repository.createTurn(
                                                    new ConversationModels.TurnCreation(
                                                            turn,
                                                            plan.modelProfileId(),
                                                            plan.promptVersion(),
                                                            plan.currency(),
                                                            plan.reservedCost(),
                                                            c.request().traceId(),
                                                            command.retryOfTurnId()));
                                            require(
                                                    repository.claim(
                                                            tenant(c),
                                                            sessionId,
                                                            turnId,
                                                            session.lastSequenceNo() + 2),
                                                    ErrorCode.TURN_IN_PROGRESS);
                                            repository.insertMessage(
                                                    new ConversationModels.Message(
                                                            ids.next(),
                                                            tenant(c),
                                                            sessionId,
                                                            turnId,
                                                            "USER",
                                                            session.lastSequenceNo() + 1,
                                                            command.question(),
                                                            "FINAL",
                                                            time));
                                            repository.insertMessage(
                                                    new ConversationModels.Message(
                                                            ids.next(),
                                                            tenant(c),
                                                            sessionId,
                                                            turnId,
                                                            "ASSISTANT",
                                                            session.lastSequenceNo() + 2,
                                                            "",
                                                            "PARTIAL",
                                                            time));
                                            execution.reserve(c, turnId, plan);
                                            created.set(true);
                                            return turnId;
                                        }));
        var persisted = ownedTurn(c, id);
        return new Started(turn(c, id), !created.get(), persisted.startedAt());
    }

    private boolean visible(
            ExecutionContext c, ConversationModels.Turn turn, List<Source> sources) {
        if (sources.isEmpty() && turn.status() == TurnStatus.COMPLETED) return false;
        if (turn.evidenceSnapshotJson() == null && turn.status() == TurnStatus.COMPLETED)
            return false;
        if (sources.stream().anyMatch(s -> !"AVAILABLE".equals(s.state()))) return false;
        return sources.isEmpty()
                || knowledge.recheck(
                        c,
                        sources.stream().map(ConversationApplicationService::sourceDto).toList(),
                        true);
    }

    @Override
    public Turn turn(ExecutionContext c, ResourceId id) {
        verify(c);
        var t = ownedTurn(c, id);
        var assistant = repository.assistant(tenant(c), id);
        boolean visible = visible(c, t, repository.sources(tenant(c), id));
        return new Turn(
                t.id(),
                t.sessionId(),
                t.status().name(),
                assistant == null ? null : assistant.id(),
                assistant == null || !visible ? null : assistant.content(),
                !visible ? "REDACTED" : assistant == null ? null : assistant.contentStatus(),
                true);
    }

    @Override
    public Turn byKey(ExecutionContext c, ResourceId sessionId, String key) {
        verify(c);
        owned(c, sessionId, false);
        require(key != null && key.matches("[!-~]{1,128}"), ErrorCode.VALIDATION_ERROR);
        var t = repository.byKey(tenant(c), sessionId, key);
        if (t == null) throw unavailable();
        return turn(c, t.id());
    }

    @Override
    public Page<Message> messages(ExecutionContext c, ResourceId sessionId, String cursor) {
        verify(c);
        owned(c, sessionId, false);
        String route = "conversation:messages:" + sessionId;
        var window = cursors.decode(c, route, cursor);
        var all = repository.messages(tenant(c), sessionId, window, 21);
        var page = all.subList(0, Math.min(all.size(), 20));
        var result = new ArrayList<Message>();
        for (var msg : page) {
            var sources = repository.sources(tenant(c), msg.turnId());
            boolean show =
                    !"ASSISTANT".equals(msg.role())
                            || visible(c, ownedTurn(c, msg.turnId()), sources);
            var citations =
                    !show
                            ? List.<Citation>of()
                            : repository.citations(tenant(c), msg.id(), sources).stream()
                                    .map(item -> citation(c, msg.id(), item.number()))
                                    .toList();
            result.add(
                    new Message(
                            msg.id(),
                            msg.turnId(),
                            msg.role(),
                            msg.sequenceNo(),
                            show ? msg.content() : null,
                            show ? msg.contentStatus() : "REDACTED",
                            show ? "NORMAL" : "RESTRICTED",
                            citations.size(),
                            citations));
        }
        String next =
                all.size() > 20
                        ? cursors.encode(
                                c, route, window, page.getLast().createdAt(), page.getLast().id())
                        : null;
        return new Page<>(List.copyOf(result), next);
    }

    @Override
    public Citation citation(ExecutionContext c, ResourceId messageId, int number) {
        verify(c);
        require(number >= 1 && number <= 24, ErrorCode.VALIDATION_ERROR);
        var msg = repository.message(tenant(c), messageId);
        if (msg == null || !"ASSISTANT".equals(msg.role())) throw unavailable();
        var turn = ownedTurn(c, msg.turnId());
        var sources = repository.sources(tenant(c), msg.turnId());
        if (!visible(c, turn, sources))
            return new Citation(number, "RESTRICTED", null, null, null, "PERMISSION_CHANGED");
        var saved =
                repository.citations(tenant(c), messageId, sources).stream()
                        .filter(item -> item.number() == number)
                        .findFirst()
                        .orElseThrow(ConversationApplicationService::unavailable);
        var source = knowledge.read(c, sourceDto(saved.source()), true);
        if (source == null)
            return new Citation(number, "RESTRICTED", null, null, null, "SOURCE_UNAVAILABLE");
        return new Citation(
                number, "AVAILABLE", source.title(), source.content(), source.location(), null);
    }

    @Override
    public Feedback feedback(ExecutionContext c, ResourceId messageId, FeedbackCommand command) {
        verify(c);
        require(Set.of("UP", "DOWN").contains(command.rating()), ErrorCode.VALIDATION_ERROR);
        if (command.reasonCode() != null) bounded(command.reasonCode(), 64, true);
        if (command.comment() != null) bounded(command.comment(), 1024, true);
        return transactions.execute(
                status -> {
                    var msg = repository.message(tenant(c), messageId);
                    if (msg == null || !"ASSISTANT".equals(msg.role())) throw unavailable();
                    owned(c, msg.sessionId(), true);
                    require(
                            !"REDACTED".equals(msg.contentStatus())
                                    && visible(
                                            c,
                                            ownedTurn(c, msg.turnId()),
                                            repository.sources(tenant(c), msg.turnId())),
                            ErrorCode.RESOURCE_UNAVAILABLE);
                    repository.feedback(
                            tenant(c),
                            member(c),
                            new ConversationModels.Feedback(
                                    messageId,
                                    command.rating(),
                                    command.reasonCode(),
                                    command.comment()));
                    return new Feedback(
                            messageId, command.rating(), command.reasonCode(), command.comment());
                });
    }

    @Override
    public Turn cancel(ExecutionContext c, ResourceId id) {
        verify(c);
        var t = ownedTurn(c, id);
        var s = owned(c, t.sessionId(), false);
        finish(c, id, TurnStatus.CANCELLED, "USER_CANCELLED", null);
        try {
            ai.cancel(c, scope(c, t, s.kbIds()), "USER_CANCELLED");
        } catch (RuntimeException ignored) {
            // Durable cancellation is authoritative; usage stays UNKNOWN until reconciled.
        }
        return turn(c, id);
    }

    private boolean finish(
            ExecutionContext c,
            ResourceId id,
            TurnStatus outcome,
            String failure,
            AiGenerationGateway.Usage usage) {
        return finish(c, id, outcome, failure, usage, null);
    }

    private boolean finish(
            ExecutionContext c,
            ResourceId id,
            TurnStatus outcome,
            String failure,
            AiGenerationGateway.Usage usage,
            Instant firstEffectiveAt) {
        Runnable[] committedObservation = {null};
        boolean won =
                Boolean.TRUE.equals(
                        transactions.execute(
                                status -> {
                                    var original = repository.turn(tenant(c), id, false);
                                    if (original == null) throw unavailable();
                                    var session =
                                            repository.sessionForControl(
                                                    tenant(c), original.sessionId(), true);
                                    if (session == null
                                            || (c.tenant().memberId() != null
                                                    && !session.ownerMemberId()
                                                            .equals(c.tenant().memberId())))
                                        throw unavailable();
                                    var current = repository.turn(tenant(c), id, true);
                                    if (TurnPolicy.terminal(current.status())) return false;
                                    TurnPolicy.requireTransition(current.status(), outcome);
                                    boolean changed =
                                            repository.transition(
                                                    tenant(c),
                                                    id,
                                                    current.status(),
                                                    outcome,
                                                    failure,
                                                    "{\"schemaVersion\":1,\"status\":\""
                                                            + outcome
                                                            + "\"}",
                                                    now());
                                    require(changed, ErrorCode.VERSION_CONFLICT);
                                    execution.settle(c, id, usage);
                                    execution.releaseUndispatched(c, id);
                                    boolean ownLease = false;
                                    try {
                                        execution.checkAndRenew(c, id);
                                        ownLease = true;
                                    } catch (BusinessException lost) {
                                        // Losing a lease must never release a replacement lease or
                                        // a later
                                        // active turn.
                                    }
                                    if (releasePolicy.mayRelease(
                                            outcome, session.activeTurnId(), id, ownLease)) {
                                        require(
                                                repository.release(tenant(c), session.id(), id),
                                                ErrorCode.VERSION_CONFLICT);
                                        execution.releaseLease(c, id);
                                    }
                                    boolean answerable = outcome == TurnStatus.COMPLETED;
                                    boolean withinFiveSeconds =
                                            answerable
                                                    && firstEffectiveAt != null
                                                    && !firstEffectiveAt.isBefore(
                                                            current.startedAt())
                                                    && !firstEffectiveAt.isAfter(
                                                            current.startedAt().plusSeconds(5));
                                    Runnable observation =
                                            () ->
                                                    recordTerminal(
                                                            outcome, answerable, withinFiveSeconds);
                                    if (TransactionSynchronizationManager
                                            .isSynchronizationActive()) {
                                        TransactionSynchronizationManager.registerSynchronization(
                                                new TransactionSynchronization() {
                                                    @Override
                                                    public void afterCommit() {
                                                        observation.run();
                                                    }
                                                });
                                    } else if (!TransactionSynchronizationManager
                                            .isActualTransactionActive()) {
                                        // TransactionOperations test doubles complete at execute
                                        // return.
                                        committedObservation[0] = observation;
                                    }
                                    return true;
                                }));
        if (won && committedObservation[0] != null) committedObservation[0].run();
        return won;
    }

    private void recordTerminal(TurnStatus outcome, boolean answerable, boolean withinFiveSeconds) {
        var observed =
                switch (outcome) {
                    case COMPLETED -> ConversationTelemetry.Outcome.SUCCESS;
                    case FAILED, FAILED_PARTIAL -> ConversationTelemetry.Outcome.FAILURE;
                    case REFUSED -> ConversationTelemetry.Outcome.REFUSED;
                    case CANCELLED -> ConversationTelemetry.Outcome.CANCELLED;
                    case INTERRUPTED -> ConversationTelemetry.Outcome.INTERRUPT;
                    default -> throw new IllegalArgumentException("TERMINAL_OUTCOME_REQUIRED");
                };
        try {
            telemetry.terminalCommitted(observed, answerable, withinFiveSeconds);
        } catch (RuntimeException metricsFailure) {
            // A metrics exporter failure cannot change the committed business outcome.
        }
    }

    public void cancelForRetention(ExecutionContext c, ResourceId id) {
        finish(c, id, TurnStatus.CANCELLED, "SOURCE_REMOVED", null);
        var turn = repository.turn(tenant(c), id, false);
        var session = repository.sessionForControl(tenant(c), turn.sessionId(), false);
        try {
            ai.cancel(c, scope(c, turn, session.kbIds()), "SOURCE_REMOVED");
        } catch (RuntimeException dependencyFailure) {
            /* Durable cancellation prevents later output. */
        }
    }

    @Override
    public ResourceId requireModelCallOwner(
            com.zhuxing.cskb.common.context.TenantContext context, ResourceId id) {
        var turn = repository.turn(context.tenantId(), id, false);
        if (turn == null) throw unavailable();
        var session = repository.sessionForControl(context.tenantId(), turn.sessionId(), false);
        if (session == null
                || !session.ownerMemberId().equals(turn.requestedBy())
                || (context.memberId() != null && !context.memberId().equals(turn.requestedBy())))
            throw unavailable();
        return turn.requestedBy();
    }

    private RetrievalGateway.Scope scope(
            ExecutionContext c, ConversationModels.Turn t, List<ResourceId> kbIds) {
        return new RetrievalGateway.Scope(
                tenant(c), kbIds, t.id(), t.authzEpoch(), t.generation(), now().plusSeconds(60));
    }

    private void check(
            ExecutionContext c,
            ResourceId id,
            Instant deadline,
            List<Source> current,
            List<Source> historical) {
        require(now().isBefore(deadline), ErrorCode.MODEL_TIMEOUT);
        verify(c);
        require(!TurnPolicy.terminal(ownedTurn(c, id).status()), ErrorCode.VERSION_CONFLICT);
        execution.checkAndRenew(c, id);
        require(
                current.isEmpty()
                        || knowledge.recheck(
                                c,
                                current.stream()
                                        .map(ConversationApplicationService::sourceDto)
                                        .toList(),
                                false),
                ErrorCode.EVIDENCE_INVALID);
        require(
                historical.isEmpty()
                        || knowledge.recheck(
                                c,
                                historical.stream()
                                        .map(ConversationApplicationService::sourceDto)
                                        .toList(),
                                true),
                ErrorCode.EVIDENCE_INVALID);
    }

    private record HistoryContext(
            List<AiGenerationGateway.History> messages, List<Source> sources) {}

    private HistoryContext history(ExecutionContext c, ConversationModels.Turn t) {
        var messages = new ArrayList<AiGenerationGateway.History>();
        var dependencies = new ArrayList<Source>();
        int budget = 0;
        var turns = new ArrayList<>(repository.recentComplete(tenant(c), t.sessionId(), t.id()));
        Collections.reverse(turns);
        for (var previous : turns) {
            var sources = repository.sources(tenant(c), previous.id());
            if (!visible(c, previous, sources)) continue;
            var pair = repository.turnMessages(tenant(c), previous.id());
            int cost =
                    pair.stream()
                            .mapToInt(m -> m.content().codePointCount(0, m.content().length()))
                            .sum();
            if (pair.size() != 2
                    || pair.stream().anyMatch(m -> !"FINAL".equals(m.contentStatus()))
                    || cost + budget > 2000) continue;
            budget += cost;
            messages.addAll(
                    pair.stream()
                            .map(m -> new AiGenerationGateway.History(m.role(), m.content()))
                            .toList());
            dependencies.addAll(sources);
        }
        return new HistoryContext(List.copyOf(messages), List.copyOf(dependencies));
    }

    private static ConversationSource sourceDto(Source s) {
        return new ConversationSource(
                s.kbId(),
                s.documentId(),
                s.versionId(),
                s.manifestId(),
                s.chunkId(),
                s.indexBuildId(),
                s.generation(),
                s.contentHash(),
                s.authzEpoch(),
                s.content(),
                s.title(),
                new Location(
                        s.location().pageStart(),
                        s.location().pageEnd(),
                        s.location().headingPath(),
                        s.location().charStart(),
                        s.location().charEnd()),
                s.tokenCount());
    }

    private static Source source(ConversationSource s) {
        return new Source(
                s.kbId(),
                s.documentId(),
                s.versionId(),
                s.manifestId(),
                s.chunkId(),
                s.indexBuildId(),
                s.generation(),
                s.contentHash(),
                s.authzEpoch(),
                s.content(),
                s.title(),
                new ConversationModels.Location(
                        s.location().pageStart(),
                        s.location().pageEnd(),
                        s.location().headingPath(),
                        s.location().charStart(),
                        s.location().charEnd()),
                s.tokenCount(),
                "AVAILABLE");
    }

    @Override
    public void generate(ExecutionContext c, ResourceId id, EventSink sink) {
        var buffer = new StringBuilder();
        Instant[] firstEffectiveAt = {null};
        AiGenerationGateway.Usage[] usage = {null};
        AiGenerationGateway.Stream stream = null;
        ConversationExecutionGateway.Watch watch = null;
        var activeStream =
                new java.util.concurrent.atomic.AtomicReference<AiGenerationGateway.Stream>();
        var leaseLost = new AtomicBoolean();
        ConversationModels.Turn initial = ownedTurn(c, id);
        var session = owned(c, initial.sessionId(), false);
        Instant deadline = initial.startedAt().plusSeconds(90);
        var wireScope = scope(c, initial, session.kbIds());
        boolean claimed =
                Boolean.TRUE.equals(
                        transactions.execute(
                                status -> {
                                    owned(c, initial.sessionId(), true);
                                    execution.checkAndRenew(c, id);
                                    return repository.transition(
                                            tenant(c),
                                            id,
                                            TurnStatus.CREATED,
                                            TurnStatus.RETRIEVING,
                                            null,
                                            null,
                                            now());
                                }));
        if (!claimed) return;
        try {
            sink.accept(
                    new Event(
                            "meta",
                            new StreamEvents.Meta(
                                    id,
                                    initial.sessionId(),
                                    c.request().requestId(),
                                    initial.startedAt())));
            sink.accept(new Event("status", new StreamEvents.Status("RETRIEVING", "正在检索资料")));
            var snapshot = knowledge.snapshot(c, session.kbIds());
            require(snapshot.generation().equals(initial.generation()), ErrorCode.EVIDENCE_INVALID);
            if (!snapshot.publishedKnowledge()) {
                refuse(c, id, "NO_PUBLISHED_KNOWLEDGE", sink);
                return;
            }
            var candidates =
                    retrieval.search(
                            c,
                            new RetrievalGateway.Request(
                                    wireScope,
                                    question(c, id),
                                    session.kbIds(),
                                    initial.generation(),
                                    snapshot.embeddingProfileSignature(),
                                    40));
            require(candidates.size() <= 80, ErrorCode.SEARCH_UPSTREAM_ERROR);
            var approved = knowledge.approve(c, session.kbIds(), initial.generation(), candidates);
            require(
                    approved.stream()
                            .allMatch(
                                    s ->
                                            session.kbIds().contains(s.kbId())
                                                    && initial.generation().equals(s.generation())
                                                    && candidates.stream()
                                                            .anyMatch(
                                                                    candidate ->
                                                                            candidate
                                                                                            .chunkId()
                                                                                            .equals(
                                                                                                    s
                                                                                                            .chunkId())
                                                                                    && candidate
                                                                                            .manifestId()
                                                                                            .equals(
                                                                                                    s
                                                                                                            .manifestId())
                                                                                    && candidate
                                                                                            .versionId()
                                                                                            .equals(
                                                                                                    s
                                                                                                            .versionId())
                                                                                    && candidate
                                                                                            .indexBuildId()
                                                                                            .equals(
                                                                                                    s
                                                                                                            .indexBuildId()))),
                    ErrorCode.EVIDENCE_INVALID);
            var sources =
                    EvidencePolicy.select(
                            approved.stream().map(ConversationApplicationService::source).toList());
            if (sources.isEmpty()) {
                refuse(c, id, "NO_RELEVANT_EVIDENCE", sink);
                return;
            }
            var historical = history(c, initial);
            var dependencies = new LinkedHashMap<String, Source>();
            historical
                    .sources()
                    .forEach(s -> dependencies.put(s.chunkId() + ":" + s.indexBuildId(), s));
            sources.forEach(s -> dependencies.put(s.chunkId() + ":" + s.indexBuildId(), s));
            var plan = execution.pinnedPlan(c, id);
            transactions.executeWithoutResult(
                    status -> {
                        owned(c, initial.sessionId(), true);
                        check(c, id, deadline, sources, historical.sources());
                        repository.saveSources(
                                tenant(c),
                                id,
                                List.copyOf(dependencies.values()),
                                "{\"schemaVersion\":1,\"approvedChunkIds\":["
                                        + sources.stream()
                                                .map(s -> "\"" + s.chunkId().value() + "\"")
                                                .reduce((a, b) -> a + "," + b)
                                                .orElse("")
                                        + "]}");
                        require(
                                repository.transition(
                                        tenant(c),
                                        id,
                                        TurnStatus.RETRIEVING,
                                        TurnStatus.GENERATING,
                                        null,
                                        null,
                                        now()),
                                ErrorCode.VERSION_CONFLICT);
                    });
            var evidence = new ArrayList<AiGenerationGateway.Evidence>();
            for (int n = 0; n < sources.size(); n++) {
                var s = sourceDto(sources.get(n));
                evidence.add(
                        new AiGenerationGateway.Evidence(
                                Integer.toString(n + 1),
                                s.chunkId(),
                                s.content(),
                                s.contentHash(),
                                s.title(),
                                s.versionId(),
                                s.location()));
            }
            check(c, id, deadline, sources, historical.sources());
            watch =
                    execution.watch(
                            c,
                            id,
                            () -> check(c, id, deadline, sources, historical.sources()),
                            () -> {
                                leaseLost.set(true);
                                var active = activeStream.get();
                                if (active != null) active.close();
                            });
            String callId = execution.prepareDispatch(c, id);
            require(callId != null && callId.length() >= 8, ErrorCode.VERSION_CONFLICT);
            sink.accept(new Event("status", new StreamEvents.Status("GENERATING", "正在生成回答")));
            stream =
                    ai.open(
                            c,
                            callId,
                            new AiGenerationGateway.Request(
                                    scope(c, initial, session.kbIds()),
                                    question(c, id),
                                    historical.messages(),
                                    List.copyOf(evidence),
                                    plan.chatProfileSignature(),
                                    plan.promptVersion(),
                                    plan.maxTokens(),
                                    plan.modelProfileId(),
                                    plan.profileRevision()));
            activeStream.set(stream);
            require(!leaseLost.get(), ErrorCode.VERSION_CONFLICT);
            int[] seq = {0};
            int[] emitted = {0};
            boolean[] ended = {false};
            Instant[] checkpoint = {now()};
            stream.read(
                    frame -> {
                        require(!ended[0], ErrorCode.MODEL_UPSTREAM_ERROR);
                        check(c, id, deadline, sources, historical.sources());
                        switch (frame.event()) {
                            case "delta" -> {
                                require(
                                        frame.seq() == ++seq[0]
                                                && frame.text() != null
                                                && !frame.text().isEmpty()
                                                && frame.text().length() <= 4096,
                                        ErrorCode.MODEL_UPSTREAM_ERROR);
                                buffer.append(frame.text());
                                require(buffer.length() <= 131072, ErrorCode.REQUEST_TOO_LARGE);
                                EvidencePolicy.citations(buffer.toString(), sources.size(), false);
                                int safeEnd = buffer.length();
                                int open = buffer.lastIndexOf("[");
                                if (open >= emitted[0] && buffer.indexOf("]", open) < 0) {
                                    require(
                                            buffer.length() - open <= 16,
                                            ErrorCode.EVIDENCE_INVALID);
                                    safeEnd = open;
                                }
                                while (emitted[0] < safeEnd) {
                                    int end = Math.min(safeEnd, emitted[0] + 1024);
                                    if (end < safeEnd
                                            && Character.isHighSurrogate(buffer.charAt(end - 1)))
                                        end--;
                                    String delta = buffer.substring(emitted[0], end);
                                    sink.accept(
                                            new Event(
                                                    "answer_delta",
                                                    new StreamEvents.Delta(emitted[0] + 1, delta)));
                                    if (firstEffectiveAt[0] == null && !delta.isBlank()) {
                                        firstEffectiveAt[0] = clock.instant();
                                    }
                                    emitted[0] = end;
                                }
                                if (!now().isBefore(checkpoint[0].plusSeconds(2))) {
                                    String text = buffer.toString();
                                    transactions.executeWithoutResult(
                                            status -> {
                                                check(
                                                        c,
                                                        id,
                                                        deadline,
                                                        sources,
                                                        historical.sources());
                                                repository.checkpoint(
                                                        tenant(c), id, text, false, "PARTIAL");
                                            });
                                    checkpoint[0] = now();
                                }
                            }
                            case "usage" -> {
                                require(
                                        frame.usage() != null
                                                && callId.equals(frame.usage().callId())
                                                && usage[0] == null,
                                        ErrorCode.MODEL_UPSTREAM_ERROR);
                                usage[0] = frame.usage();
                            }
                            case "end" -> {
                                require(
                                        "STOP".equals(frame.finishReason())
                                                && (!frame.usageReported() || usage[0] != null),
                                        ErrorCode.MODEL_UPSTREAM_ERROR);
                                ended[0] = true;
                            }
                            default -> throw new BusinessException(ErrorCode.MODEL_UPSTREAM_ERROR);
                        }
                    });
            require(ended[0] && emitted[0] == buffer.length(), ErrorCode.MODEL_UPSTREAM_ERROR);
            var citationNos = EvidencePolicy.citations(buffer.toString(), sources.size(), true);
            var assistant = repository.assistant(tenant(c), id);
            transactions.executeWithoutResult(
                    status -> {
                        owned(c, initial.sessionId(), true);
                        check(c, id, deadline, sources, historical.sources());
                        repository.checkpoint(tenant(c), id, buffer.toString(), true, "FINAL");
                        repository.saveCitations(
                                tenant(c),
                                assistant.id(),
                                citationNos.stream()
                                        .map(
                                                n ->
                                                        new ConversationModels.Citation(
                                                                n, sources.get(n - 1)))
                                        .toList());
                        require(
                                finish(
                                        c,
                                        id,
                                        TurnStatus.COMPLETED,
                                        null,
                                        usage[0],
                                        firstEffectiveAt[0]),
                                ErrorCode.VERSION_CONFLICT);
                    });
            for (int number : citationNos) {
                var s = sources.get(number - 1);
                sink.accept(
                        new Event(
                                "citation",
                                new StreamEvents.Citation(
                                        number,
                                        s.title(),
                                        location(s.location()),
                                        "/api/v1/chat/messages/"
                                                + assistant.id()
                                                + "/citations/"
                                                + number)));
            }
            sink.accept(
                    new Event(
                            "done",
                            new StreamEvents.Done(
                                    id, "COMPLETED", assistant.id(), citationNos.size(), true)));
        } catch (RuntimeException failure) {
            ErrorCode code =
                    failure instanceof BusinessException business
                            ? business.code()
                            : ErrorCode.MODEL_UPSTREAM_ERROR;
            TurnStatus outcome =
                    failure instanceof StreamClosedException
                            ? TurnStatus.CANCELLED
                            : buffer.isEmpty() ? TurnStatus.FAILED : TurnStatus.FAILED_PARTIAL;
            boolean persisted = false;
            boolean interrupted = Thread.interrupted();
            try {
                transactions.executeWithoutResult(
                        status -> {
                            var t = ownedTurn(c, id);
                            owned(c, t.sessionId(), true);
                            var current = repository.turn(tenant(c), id, true);
                            if (current.status() == TurnStatus.CANCELLED && !buffer.isEmpty()) {
                                repository.checkpoint(
                                        tenant(c), id, buffer.toString(), false, "PARTIAL");
                            } else if (!TurnPolicy.terminal(current.status())) {
                                repository.checkpoint(
                                        tenant(c), id, buffer.toString(), false, "PARTIAL");
                                finish(c, id, outcome, code.name(), usage[0]);
                            }
                        });
                persisted = true;
            } catch (RuntimeException persistenceFailure) {
                // A later watchdog reconciles durable IN_FLIGHT as UNKNOWN, never regenerates.
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
            try {
                ai.cancel(c, scope(c, initial, session.kbIds()), outcome.name());
            } catch (RuntimeException ignored) {
            }
            try {
                sink.accept(
                        new Event(
                                "error",
                                new StreamEvents.Error(
                                        code.name(), code.safeMessage(), false, persisted, id)));
            } catch (RuntimeException disconnected) {
            }
        } finally {
            if (watch != null) watch.close();
            if (stream != null) stream.close();
        }
    }

    private String question(ExecutionContext c, ResourceId id) {
        return repository.turnMessages(tenant(c), id).stream()
                .filter(m -> "USER".equals(m.role()))
                .findFirst()
                .orElseThrow(ConversationApplicationService::unavailable)
                .content();
    }

    @Override
    public void assertStreamOutputAllowed(ExecutionContext c, ResourceId id) {
        verify(c);
        var t = ownedTurn(c, id);
        var sources = repository.sources(tenant(c), id);
        require(visible(c, t, sources), ErrorCode.EVIDENCE_INVALID);
        if (!TurnPolicy.terminal(t.status())) execution.checkAndRenew(c, id);
    }

    private void refuse(ExecutionContext c, ResourceId id, String reason, EventSink sink) {
        String text = "现有已发布资料不足以回答，请补充相关资料或问题条件。";
        transactions.executeWithoutResult(
                status -> {
                    var t = ownedTurn(c, id);
                    owned(c, t.sessionId(), true);
                    require(
                            !TurnPolicy.terminal(repository.turn(tenant(c), id, true).status()),
                            ErrorCode.VERSION_CONFLICT);
                    repository.checkpoint(tenant(c), id, text, true, "FINAL");
                    require(
                            finish(c, id, TurnStatus.REFUSED, reason, null),
                            ErrorCode.VERSION_CONFLICT);
                });
        var assistant = repository.assistant(tenant(c), id);
        sink.accept(new Event("refusal", new StreamEvents.Refusal(reason, text, List.of())));
        sink.accept(
                new Event("done", new StreamEvents.Done(id, "REFUSED", assistant.id(), 0, true)));
    }

    private static String location(ConversationModels.Location location) {
        if (location.pageStart() != null) return "第" + location.pageStart() + "页";
        return Objects.toString(location.headingPath(), "")
                + " 字符 "
                + location.charStart()
                + "–"
                + location.charEnd();
    }

    @Override
    public int interruptExpired(ExecutionContext c, Instant cutoff, int limit) {
        require(limit >= 1 && limit <= 100, ErrorCode.VALIDATION_ERROR);
        int count = 0;
        for (var t : repository.expired(tenant(c), cutoff, limit)) {
            if (finish(c, t.id(), TurnStatus.INTERRUPTED, "WATCHDOG_EXPIRED", null)) {
                count++;
                var session = repository.sessionForControl(tenant(c), t.sessionId(), false);
                try {
                    ai.cancel(c, scope(c, t, session.kbIds()), "WATCHDOG_EXPIRED");
                } catch (RuntimeException upstreamFailure) {
                    /* Durable terminal state prevents further output. */
                }
            }
        }
        return count;
    }
}
