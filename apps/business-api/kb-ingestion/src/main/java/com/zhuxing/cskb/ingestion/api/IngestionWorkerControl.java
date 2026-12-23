package com.zhuxing.cskb.ingestion.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

public interface IngestionWorkerControl {
    record Claim(int attempt, long fencingToken, String workerId) {}

    record Heartbeat(int attempt, long fencingToken, String workerId, String stage, int progress) {}

    record Allocate(int attempt, long fencingToken, int chunkCount) {}

    record ClaimResult(
            ResourceId jobId,
            String disposition,
            String messageDisposition,
            int attempt,
            long fencingToken,
            Instant leaseExpiresAt,
            boolean cancelRequested,
            String terminalStatus,
            String workJson) {}

    record HeartbeatResult(
            ResourceId jobId,
            int attempt,
            long fencingToken,
            Instant leaseExpiresAt,
            boolean cancelRequested,
            String stage) {}

    record ChunkAllocation(
            ResourceId jobId, int attempt, long fencingToken, List<ResourceId> chunkIds) {}

    record Completion(
            int attempt, long fencingToken, String workerId, String eventId, String manifestJson) {}

    ClaimResult claim(ExecutionContext context, ResourceId jobId, Claim command);

    HeartbeatResult heartbeat(ExecutionContext context, ResourceId jobId, Heartbeat command);

    ChunkAllocation allocate(ExecutionContext context, ResourceId jobId, Allocate command);

    void complete(ExecutionContext context, ResourceId jobId, Completion command);

    int rescue(ExecutionContext context, int limit);
}
