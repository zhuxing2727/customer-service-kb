package com.zhuxing.cskb.conversation.infrastructure.persistence.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.common.pagination.CursorWindow;
import com.zhuxing.cskb.conversation.domain.model.ConversationModels.*;
import com.zhuxing.cskb.conversation.domain.model.TurnStatus;
import com.zhuxing.cskb.conversation.domain.policy.EvidencePolicy;
import com.zhuxing.cskb.conversation.domain.policy.TurnPolicy;
import com.zhuxing.cskb.conversation.domain.repository.ConversationRepository;
import com.zhuxing.cskb.conversation.infrastructure.persistence.entity.*;
import com.zhuxing.cskb.conversation.infrastructure.persistence.mapper.*;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

public final class MybatisConversationRepository implements ConversationRepository {
    @Override
    public Session sessionForControl(ResourceId tenant, ResourceId id, boolean lock) {
        return session(
                lock
                        ? sessions.controlLock(id(tenant), id(id))
                        : sessions.control(id(tenant), id(id)));
    }

    private final ChatSessionMapper sessions;
    private final ChatTurnMapper turns;
    private final ChatMessageMapper messages;
    private final TurnSourceMapper sources;
    private final MessageCitationMapper citations;
    private final MessageFeedbackMapper feedback;
    private final ObjectMapper json;
    private final IdGenerator ids;
    private final Clock clock;

    public MybatisConversationRepository(
            ChatSessionMapper sessions,
            ChatTurnMapper turns,
            ChatMessageMapper messages,
            TurnSourceMapper sources,
            MessageCitationMapper citations,
            MessageFeedbackMapper feedback,
            ObjectMapper json,
            IdGenerator ids,
            Clock clock) {
        this.sessions = sessions;
        this.turns = turns;
        this.messages = messages;
        this.sources = sources;
        this.citations = citations;
        this.feedback = feedback;
        this.json = json;
        this.ids = ids;
        this.clock = clock;
    }

    private static String id(ResourceId id) {
        return id == null ? null : id.value();
    }

    private static ResourceId resource(String id) {
        return id == null ? null : new ResourceId(id);
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("CONVERSATION_JSON_INVALID", failure);
        }
    }

    private Session session(ChatSessionEntity r) {
        if (r == null) return null;
        try {
            var scope = json.readTree(r.kbScopeJson).required("kbIds");
            var kbIds = new ArrayList<ResourceId>();
            for (var kb : scope) kbIds.add(new ResourceId(kb.asText()));
            return new Session(
                    resource(r.id),
                    resource(r.tenantId),
                    resource(r.ownerMemberId),
                    r.title,
                    List.copyOf(kbIds),
                    resource(r.activeTurnId),
                    r.lastSequenceNo,
                    r.rowVersion,
                    r.status,
                    r.createdAt);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("SESSION_SCOPE_INVALID", invalid);
        }
    }

    private static Turn turn(ChatTurnEntity r) {
        return r == null
                ? null
                : new Turn(
                        resource(r.id),
                        resource(r.tenantId),
                        resource(r.sessionId),
                        resource(r.requestedBy),
                        r.turnNo,
                        r.idempotencyKey,
                        r.requestHash,
                        TurnStatus.valueOf(r.status),
                        r.failureCode,
                        r.retrievalGeneration,
                        r.authzEpochSnapshot,
                        r.startedAt,
                        r.updatedAt,
                        r.evidenceSnapshotJson);
    }

    private static Message message(ChatMessageEntity r) {
        return r == null
                ? null
                : new Message(
                        resource(r.id),
                        resource(r.tenantId),
                        resource(r.sessionId),
                        resource(r.turnId),
                        r.role,
                        r.sequenceNo,
                        r.content,
                        r.contentStatus,
                        r.createdAt);
    }

    @Override
    public Session session(ResourceId tenant, ResourceId member, ResourceId id, boolean lock) {
        return session(
                lock
                        ? sessions.lock(id(tenant), id(member), id(id))
                        : sessions.find(id(tenant), id(member), id(id)));
    }

    @Override
    public List<Session> sessions(
            ResourceId tenant, ResourceId member, CursorWindow window, int limit) {
        return sessions
                .page(
                        id(tenant),
                        id(member),
                        window.after().createdAt(),
                        id(window.after().id()),
                        window.upperBound().createdAt(),
                        id(window.upperBound().id()),
                        limit)
                .stream()
                .map(this::session)
                .toList();
    }

    @Override
    public void createSession(Session s) {
        var r = new ChatSessionEntity();
        r.id = id(s.id());
        r.tenantId = id(s.tenantId());
        r.ownerMemberId = id(s.ownerMemberId());
        r.title = s.title();
        r.kbScopeJson =
                write(
                        Map.of(
                                "schemaVersion",
                                1,
                                "kbIds",
                                s.kbIds().stream().map(ResourceId::value).toList()));
        r.createdAt = s.createdAt();
        sessions.create(r);
    }

    @Override
    public boolean rename(ResourceId tenant, ResourceId session, String title, long version) {
        return sessions.rename(id(tenant), id(session), title, version) == 1;
    }

    @Override
    public void markDeleting(ResourceId tenant, ResourceId session) {
        sessions.deleting(id(tenant), id(session));
    }

    @Override
    public boolean claim(ResourceId tenant, ResourceId session, ResourceId turn, long sequence) {
        return sessions.claim(id(tenant), id(session), id(turn), sequence) == 1;
    }

    @Override
    public boolean release(ResourceId tenant, ResourceId session, ResourceId turn) {
        return sessions.release(id(tenant), id(session), id(turn)) == 1;
    }

    @Override
    public Turn turn(ResourceId tenant, ResourceId id, boolean lock) {
        return turn(lock ? turns.lock(id(tenant), id(id)) : turns.find(id(tenant), id(id)));
    }

    @Override
    public Turn byKey(ResourceId tenant, ResourceId session, String key) {
        return turn(turns.byKey(id(tenant), id(session), key));
    }

    @Override
    public int nextTurnNo(ResourceId tenant, ResourceId session) {
        return turns.nextNo(id(tenant), id(session));
    }

    @Override
    public void createTurn(TurnCreation creation) {
        var t = creation.turn();
        var r = new ChatTurnEntity();
        r.id = id(t.id());
        r.tenantId = id(t.tenantId());
        r.sessionId = id(t.sessionId());
        r.requestedBy = id(t.requestedBy());
        r.turnNo = t.turnNo();
        r.idempotencyKey = t.key();
        r.requestHash = t.requestHash();
        r.retrievalGeneration = t.generation();
        r.authzEpochSnapshot = t.authzEpoch();
        r.startedAt = t.startedAt();
        r.modelProfileId = id(creation.modelProfileId());
        r.promptVersion = creation.promptVersion();
        r.currency = creation.currency();
        r.reservedCost = creation.reservedCost();
        r.traceId = creation.traceId();
        r.retryOfTurnId = id(creation.retryOfTurnId());
        turns.create(r);
    }

    @Override
    public boolean transition(
            ResourceId tenant,
            ResourceId turn,
            TurnStatus expected,
            TurnStatus status,
            String failureCode,
            String summary,
            Instant now) {
        return turns.transition(
                        id(tenant),
                        id(turn),
                        expected.name(),
                        status.name(),
                        failureCode,
                        summary,
                        TurnPolicy.terminal(status),
                        now)
                == 1;
    }

    @Override
    public void insertMessage(Message m) {
        var r = new ChatMessageEntity();
        r.id = id(m.id());
        r.tenantId = id(m.tenantId());
        r.sessionId = id(m.sessionId());
        r.turnId = id(m.turnId());
        r.role = m.role();
        r.sequenceNo = m.sequenceNo();
        r.content = m.content();
        r.contentStatus = m.contentStatus();
        r.contentSha256 = EvidencePolicy.hash(m.content());
        r.createdAt = m.createdAt();
        messages.create(r);
    }

    @Override
    public Message assistant(ResourceId tenant, ResourceId turn) {
        return message(messages.assistant(id(tenant), id(turn)));
    }

    @Override
    public Message message(ResourceId tenant, ResourceId id) {
        return message(messages.find(id(tenant), id(id)));
    }

    @Override
    public List<Message> messages(
            ResourceId tenant, ResourceId session, CursorWindow window, int limit) {
        return messages
                .page(
                        id(tenant),
                        id(session),
                        window.after().createdAt(),
                        id(window.after().id()),
                        window.upperBound().createdAt(),
                        id(window.upperBound().id()),
                        limit)
                .stream()
                .map(MybatisConversationRepository::message)
                .toList();
    }

    @Override
    public List<Turn> recentComplete(ResourceId tenant, ResourceId session, ResourceId before) {
        return turns.history(id(tenant), id(session), id(before)).stream()
                .map(MybatisConversationRepository::turn)
                .toList();
    }

    @Override
    public List<Message> turnMessages(ResourceId tenant, ResourceId turn) {
        return messages.turn(id(tenant), id(turn)).stream()
                .map(MybatisConversationRepository::message)
                .toList();
    }

    @Override
    public void checkpoint(
            ResourceId tenant, ResourceId turn, String text, boolean terminal, String status) {
        if (messages.checkpoint(id(tenant), id(turn), text, EvidencePolicy.hash(text), status) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    @Override
    public void saveSources(
            ResourceId tenant, ResourceId turn, List<Source> approved, String snapshot) {
        for (var s : approved) {
            var r = new TurnSourceEntity();
            r.id = id(ids.next());
            r.tenantId = id(tenant);
            r.turnId = id(turn);
            r.kbId = id(s.kbId());
            r.documentId = id(s.documentId());
            r.versionId = id(s.versionId());
            r.manifestId = id(s.manifestId());
            r.chunkId = id(s.chunkId());
            r.indexBuildId = id(s.indexBuildId());
            r.generation = s.generation();
            r.contentSha256 = s.contentHash();
            r.authzEpoch = s.authzEpoch();
            r.checkedAt = clock.instant();
            sources.create(r);
        }
        if (turns.evidence(id(tenant), id(turn), snapshot) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    @Override
    public List<Source> sources(ResourceId tenant, ResourceId turn) {
        return sources.list(id(tenant), id(turn)).stream()
                .map(
                        r ->
                                new Source(
                                        resource(r.kbId),
                                        resource(r.documentId),
                                        resource(r.versionId),
                                        resource(r.manifestId),
                                        resource(r.chunkId),
                                        resource(r.indexBuildId),
                                        r.generation,
                                        r.contentSha256,
                                        r.authzEpoch,
                                        "",
                                        "",
                                        new Location(null, null, null, 0, 0),
                                        0,
                                        r.sourceState))
                .toList();
    }

    @Override
    public void saveCitations(ResourceId tenant, ResourceId message, List<Citation> approved) {
        for (var item : approved) {
            var s = item.source();
            var r = new MessageCitationEntity();
            r.id = id(ids.next());
            r.tenantId = id(tenant);
            r.messageId = id(message);
            r.citationNo = item.number();
            r.documentId = id(s.documentId());
            r.versionId = id(s.versionId());
            r.manifestId = id(s.manifestId());
            r.chunkId = id(s.chunkId());
            r.documentTitleSnapshot = s.title();
            var location = new LinkedHashMap<String, Object>();
            location.put("schemaVersion", 1);
            location.put("pageStart", s.location().pageStart());
            location.put("pageEnd", s.location().pageEnd());
            location.put("headingPath", s.location().headingPath());
            location.put("charStart", s.location().charStart());
            location.put("charEnd", s.location().charEnd());
            r.locationSnapshotJson = write(location);
            r.excerptSnapshot = s.content();
            r.sourceContentSha256 = s.contentHash();
            r.status = "AVAILABLE";
            citations.create(r);
        }
    }

    @Override
    public List<Citation> citations(
            ResourceId tenant, ResourceId message, List<Source> dependencies) {
        var result = new ArrayList<Citation>();
        for (var r : citations.list(id(tenant), id(message))) {
            var source =
                    dependencies.stream()
                            .filter(
                                    s ->
                                            id(s.chunkId()).equals(r.chunkId)
                                                    && id(s.manifestId()).equals(r.manifestId)
                                                    && s.contentHash()
                                                            .equals(r.sourceContentSha256))
                            .findFirst();
            if (source.isEmpty()) continue;
            result.add(new Citation(r.citationNo, source.get()));
        }
        return List.copyOf(result);
    }

    @Override
    public void feedback(ResourceId tenant, ResourceId member, Feedback item) {
        var r = new MessageFeedbackEntity();
        r.id = id(ids.next());
        r.tenantId = id(tenant);
        r.memberId = id(member);
        r.messageId = id(item.messageId());
        r.rating = item.rating();
        r.reasonCode = item.reasonCode();
        r.comment = item.comment();
        var existing = feedback.lock(id(tenant), id(item.messageId()), id(member));
        if (existing == null) feedback.create(r);
        else {
            r.id = existing.id;
            if (feedback.change(r) != 1) throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        }
    }

    @Override
    public List<Turn> expired(ResourceId tenant, Instant cutoff, int limit) {
        return turns.expired(id(tenant), cutoff, limit).stream()
                .map(MybatisConversationRepository::turn)
                .toList();
    }
}
