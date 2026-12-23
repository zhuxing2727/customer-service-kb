package com.zhuxing.cskb.conversation.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.ConversationApi.Location;
import java.util.List;
import java.util.function.Consumer;

public interface AiGenerationGateway {
    record History(String role, String content) {}

    record Evidence(
            String evidenceId,
            ResourceId chunkId,
            String content,
            String contentHash,
            String title,
            ResourceId versionId,
            Location location) {}

    record Request(
            RetrievalGateway.Scope scope,
            String question,
            List<History> history,
            List<Evidence> approvedEvidence,
            String chatProfileSignature,
            String promptVersion,
            int maxTokens,
            ResourceId modelProfileId,
            int profileRevision) {}

    record Usage(
            String callId,
            Long inputTokens,
            Long outputTokens,
            String usageStatus,
            String providerRequestId) {}

    record Frame(
            String event,
            int seq,
            String text,
            Usage usage,
            String finishReason,
            boolean usageReported) {}

    interface Stream extends AutoCloseable {
        void read(Consumer<Frame> consumer);

        @Override
        void close();
    }

    Stream open(ExecutionContext context, String callId, Request request);

    void cancel(ExecutionContext context, RetrievalGateway.Scope scope, String reason);
}
