package com.zhuxing.cskb.ingestion.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

public interface DeletionCoordinator {
    record Delete(
            String resourceType,
            ResourceId resourceId,
            String reasonCode,
            long expectedRowVersion,
            String confirmName) {
        public Delete(String resourceType, ResourceId resourceId, String reasonCode) {
            this(resourceType, resourceId, reasonCode, 0, null);
        }
    }

    record Step(String stage, String status, String safeErrorCode) {}

    record Status(
            ResourceId deleteRequestId,
            String status,
            Instant deadlineAt,
            Instant completedAt,
            List<Step> steps) {}

    record Lease(
            ResourceId deleteRequestId,
            ResourceId stepId,
            String stage,
            String owner,
            long fencingToken,
            Instant expiresAt) {}

    int runDue(ExecutionContext context, String owner, int limit);

    Status request(ExecutionContext context, String idempotencyKey, Delete command);

    Status status(ExecutionContext context, ResourceId requestId);

    Lease claim(ExecutionContext context, ResourceId requestId, String owner);

    void execute(ExecutionContext context, Lease lease);

    void replayAfterRestore(ExecutionContext context, Instant recoveryCutoff);

    int expireUnconfirmedUploads(ExecutionContext context, int limit);
}
