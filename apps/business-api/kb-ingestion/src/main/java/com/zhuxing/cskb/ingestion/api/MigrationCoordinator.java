package com.zhuxing.cskb.ingestion.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

public interface MigrationCoordinator {
    record Plan(String targetGeneration, ResourceId targetProfileId) {}

    record Status(
            ResourceId migrationId,
            String status,
            String sourceGeneration,
            String targetGeneration,
            long totalManifests,
            long readyManifests,
            Instant rollbackUntil,
            String failureCode,
            long rowVersion) {}

    Status plan(ExecutionContext context, String idempotencyKey, Plan command);

    Status startDualWrite(ExecutionContext context, ResourceId migrationId);

    int buildBatch(
            ExecutionContext context, ResourceId migrationId, String afterManifestId, int limit);

    Status verifyAndActivate(ExecutionContext context, ResourceId migrationId);

    Status rollback(ExecutionContext context, ResourceId migrationId);

    Status status(ExecutionContext context, ResourceId migrationId);

    void requirePublicationAllowed(ExecutionContext context);

    List<String> requiredGenerations(ExecutionContext context);

    int releaseExpiredFreeze(ExecutionContext context);
}
