package com.zhuxing.cskb.conversation.infrastructure.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.ConversationApi.CreateTurn;
import com.zhuxing.cskb.conversation.application.gateway.ConversationIdempotencyGateway;
import com.zhuxing.cskb.conversation.domain.policy.EvidencePolicy;
import com.zhuxing.cskb.platform.api.IdempotencyExecutor;
import java.util.TreeMap;
import java.util.function.Supplier;

/** Shares the platform v1 canonical format for the two-field CreateTurn request. */
public final class PlatformConversationIdempotency implements ConversationIdempotencyGateway {
    private final IdempotencyExecutor executor;
    private final ObjectMapper json;

    public PlatformConversationIdempotency(IdempotencyExecutor executor, ObjectMapper json) {
        this.executor = executor;
        this.json = json;
    }

    @Override
    public String requestHash(CreateTurn request) {
        var fields = new TreeMap<String, Object>();
        fields.put("question", request.question());
        fields.put("retryOfTurnId", request.retryOfTurnId());
        try {
            return EvidencePolicy.hash("cskb-request-v1\n" + json.writeValueAsString(fields));
        } catch (java.io.IOException invalid) {
            throw new IllegalArgumentException("INVALID_CANONICAL_TURN", invalid);
        }
    }

    @Override
    public ResourceId execute(
            ExecutionContext context,
            ResourceId session,
            String key,
            CreateTurn request,
            Supplier<ResourceId> work) {
        return executor.execute(
                        context,
                        "chat.turn.create:" + session.value(),
                        key,
                        request,
                        () -> {
                            ResourceId id = work.get();
                            return new IdempotencyExecutor.Result(
                                    "CHAT_TURN",
                                    id,
                                    200,
                                    "{\"schemaVersion\":1,\"turnId\":\"" + id.value() + "\"}");
                        })
                .resourceId();
    }
}
