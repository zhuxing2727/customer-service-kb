package com.zhuxing.cskb.conversation.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

public interface ConversationApi extends ConversationModelCalls {
    record CreateSession(List<ResourceId> kbIds, String title) {}

    record RenameSession(String title, long rowVersion) {}

    record Session(
            ResourceId sessionId,
            String title,
            List<ResourceId> kbIds,
            ResourceId activeTurnId,
            long rowVersion) {}

    record Page<T>(List<T> items, String nextCursor) {}

    record CreateTurn(String question, ResourceId retryOfTurnId) {}

    record Turn(
            ResourceId turnId,
            ResourceId sessionId,
            String status,
            ResourceId messageId,
            String content,
            String contentStatus,
            boolean persisted) {}

    record Started(Turn turn, boolean replay, Instant startedAt) {}

    record Message(
            ResourceId messageId,
            ResourceId turnId,
            String role,
            long sequenceNo,
            String content,
            String contentStatus,
            String sourceVisibility,
            int citationCount,
            List<Citation> citations) {}

    record Location(
            Integer pageStart, Integer pageEnd, String headingPath, int charStart, int charEnd) {}

    record Citation(
            int citationNo,
            String status,
            String title,
            String excerpt,
            Location location,
            String reasonCode) {}

    record Feedback(ResourceId messageId, String rating, String reasonCode, String comment) {}

    record FeedbackCommand(String rating, String reasonCode, String comment) {}

    record Event(String event, Object data) {}

    @FunctionalInterface
    interface EventSink {
        void accept(Event event);
    }

    Session createSession(ExecutionContext context, CreateSession command);

    Page<Session> sessions(ExecutionContext context, String cursor);

    Session session(ExecutionContext context, ResourceId sessionId);

    Session renameSession(ExecutionContext context, ResourceId sessionId, RenameSession command);

    record DeletionAccepted(ResourceId deleteRequestId, String status, String statusUrl) {}

    DeletionAccepted deleteSession(ExecutionContext context, ResourceId sessionId);

    Page<Message> messages(ExecutionContext context, ResourceId sessionId, String cursor);

    Started start(ExecutionContext context, ResourceId sessionId, String key, CreateTurn command);

    Turn turn(ExecutionContext context, ResourceId turnId);

    Turn byKey(ExecutionContext context, ResourceId sessionId, String key);

    Turn cancel(ExecutionContext context, ResourceId turnId);

    Citation citation(ExecutionContext context, ResourceId messageId, int citationNo);

    Feedback feedback(ExecutionContext context, ResourceId messageId, FeedbackCommand command);

    /**
     * Blocking worker entry point; call only after start() has committed, on a bounded executor.
     */
    void generate(ExecutionContext context, ResourceId turnId, EventSink sink);

    void assertStreamOutputAllowed(ExecutionContext context, ResourceId turnId);

    /** Called by a tenant-scoped watchdog; never dispatches another model request. */
    int interruptExpired(ExecutionContext context, Instant cutoff, int limit);
}
