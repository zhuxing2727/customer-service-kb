package com.zhuxing.cskb.conversation.domain.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.pagination.CursorWindow;
import com.zhuxing.cskb.conversation.domain.model.ConversationModels.*;
import com.zhuxing.cskb.conversation.domain.model.TurnStatus;
import java.time.Instant;
import java.util.List;

public interface ConversationRepository {
    Session sessionForControl(ResourceId tenant, ResourceId id, boolean lock);

    Session session(ResourceId tenant, ResourceId member, ResourceId id, boolean lock);

    List<Session> sessions(ResourceId tenant, ResourceId member, CursorWindow window, int limit);

    void createSession(Session session);

    boolean rename(ResourceId tenant, ResourceId session, String title, long version);

    void markDeleting(ResourceId tenant, ResourceId session);

    boolean claim(ResourceId tenant, ResourceId session, ResourceId turn, long nextSequence);

    boolean release(ResourceId tenant, ResourceId session, ResourceId turn);

    Turn turn(ResourceId tenant, ResourceId id, boolean lock);

    Turn byKey(ResourceId tenant, ResourceId session, String key);

    int nextTurnNo(ResourceId tenant, ResourceId session);

    void createTurn(TurnCreation creation);

    boolean transition(
            ResourceId tenant,
            ResourceId turn,
            TurnStatus expected,
            TurnStatus status,
            String failureCode,
            String terminalSummary,
            Instant now);

    void insertMessage(Message message);

    Message assistant(ResourceId tenant, ResourceId turn);

    Message message(ResourceId tenant, ResourceId id);

    List<Message> messages(ResourceId tenant, ResourceId session, CursorWindow window, int limit);

    List<Turn> recentComplete(ResourceId tenant, ResourceId session, ResourceId before);

    List<Message> turnMessages(ResourceId tenant, ResourceId turn);

    void checkpoint(
            ResourceId tenant,
            ResourceId turn,
            String text,
            boolean terminal,
            String contentStatus);

    void saveSources(
            ResourceId tenant, ResourceId turn, List<Source> sources, String evidenceSnapshot);

    List<Source> sources(ResourceId tenant, ResourceId turn);

    void saveCitations(ResourceId tenant, ResourceId message, List<Citation> citations);

    List<Citation> citations(ResourceId tenant, ResourceId message, List<Source> sources);

    void feedback(ResourceId tenant, ResourceId member, Feedback feedback);

    List<Turn> expired(ResourceId tenant, Instant cutoff, int limit);
}
