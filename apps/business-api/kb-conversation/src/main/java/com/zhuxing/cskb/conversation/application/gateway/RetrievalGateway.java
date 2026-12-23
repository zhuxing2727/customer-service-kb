package com.zhuxing.cskb.conversation.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

public interface RetrievalGateway {
    record Scope(
            ResourceId tenantId,
            List<ResourceId> kbIds,
            ResourceId turnId,
            long authzEpoch,
            String generation,
            Instant expiresAt) {}

    record Request(
            Scope scope,
            String query,
            List<ResourceId> kbIds,
            String generation,
            String embeddingProfileSignature,
            int topK) {}

    record Candidate(
            ResourceId chunkId,
            ResourceId manifestId,
            ResourceId indexBuildId,
            ResourceId versionId,
            double score) {}

    List<Candidate> search(ExecutionContext context, Request request);
}
