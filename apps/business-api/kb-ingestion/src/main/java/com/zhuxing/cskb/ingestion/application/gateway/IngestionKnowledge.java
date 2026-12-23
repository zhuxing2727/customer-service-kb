package com.zhuxing.cskb.ingestion.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

/** Adapter must call knowledge.api, sharing the current transaction and lock order. */
public interface IngestionKnowledge {
    record Version(ResourceId documentId, ResourceId versionId, String workerSnapshotJson) {}

    void lockTenant(ExecutionContext context);

    void lockEditor(ExecutionContext context, ResourceId kbId);

    void lockJobResource(ExecutionContext context, ResourceId documentId);

    void requireCurrentJob(
            TenantContext context, ResourceId documentId, ResourceId versionId, ResourceId jobId);

    Version createVersion(
            ExecutionContext context,
            ResourceId kbId,
            ResourceId fileObjectId,
            String title,
            ResourceId documentId,
            ResourceId jobId,
            String sourceSha256);

    void setCurrentJob(
            ExecutionContext context,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId jobId);

    String prepareAttempt(
            ExecutionContext context,
            ResourceId jobId,
            ResourceId versionId,
            String jobType,
            int attempt,
            long fence,
            String previousSnapshotJson);

    List<ResourceId> existingChunkIds(ExecutionContext context, ResourceId manifestId);

    void validateCompletion(
            ExecutionContext context,
            ResourceId jobId,
            int attempt,
            long fence,
            String manifestJson);

    void acceptCompletion(
            ExecutionContext context,
            ResourceId jobId,
            int attempt,
            long fence,
            String manifestJson);
}
