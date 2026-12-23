package com.zhuxing.cskb.conversation.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.ConversationApi.CreateTurn;
import java.util.function.Supplier;

public interface ConversationIdempotencyGateway {
    String requestHash(CreateTurn request);

    /**
     * Implement with platform IdempotencyExecutor; operation includes session, result type
     * CHAT_TURN. Work and mapping commit atomically. Duplicate-key retry must start a fresh
     * transaction. Never bypass the pending H3 request-mismatch predicate.
     */
    ResourceId execute(
            ExecutionContext context,
            ResourceId sessionId,
            String key,
            CreateTurn request,
            Supplier<ResourceId> work);
}
