package com.zhuxing.cskb.knowledge.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

/** Trusted job boundary. Locks and allocation join the caller's active database transaction. */
public interface IngestionResources {
    void lockTenant(ExecutionContext context);

    void lockEditor(ExecutionContext context, ResourceId kbId);

    void lockJobResource(ExecutionContext context, ResourceId documentId);

    void requireCurrentJob(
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

    void validateRebuildCompletion(
            ExecutionContext context,
            ResourceId jobId,
            int attempt,
            long fencingToken,
            String resultJson);
}
