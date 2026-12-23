package com.zhuxing.cskb.ingestion.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.Map;

public interface IngestionFacade {
    record CreateUpload(ResourceId kbId, String fileName, long size, String mime) {}

    record CompleteUpload(String title, ResourceId documentId) {}

    record Upload(
            ResourceId fileObjectId,
            String uploadUrl,
            Instant expiresAt,
            Map<String, String> requiredHeaders) {}

    record Accepted(ResourceId documentId, ResourceId versionId, ResourceId jobId) {}

    record Job(
            ResourceId jobId,
            ResourceId documentId,
            String status,
            String stage,
            int progress,
            boolean retryable,
            String errorCode,
            long rowVersion) {}

    record JobAccepted(ResourceId jobId, String status) {}

    ResourceId requireModelCallOwner(
            com.zhuxing.cskb.common.context.TenantContext context, ResourceId jobId);

    boolean assignedEmbeddingProfile(
            TenantContext context,
            ResourceId jobId,
            ResourceId profileId,
            int revision,
            String signature);

    Upload createUpload(ExecutionContext context, String idempotencyKey, CreateUpload command);

    Accepted completeUpload(
            ExecutionContext context,
            ResourceId fileObjectId,
            String idempotencyKey,
            CompleteUpload command);

    Job job(ExecutionContext context, ResourceId jobId);

    JobAccepted retry(
            ExecutionContext context,
            ResourceId jobId,
            String idempotencyKey,
            long expectedRowVersion);

    JobAccepted cancel(ExecutionContext context, ResourceId jobId);
}
