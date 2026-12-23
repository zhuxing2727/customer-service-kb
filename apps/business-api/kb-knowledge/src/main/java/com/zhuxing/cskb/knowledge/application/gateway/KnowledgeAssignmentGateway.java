package com.zhuxing.cskb.knowledge.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

/** Cross-module facts supplied through public ingestion/governance APIs by the boot adapter. */
public interface KnowledgeAssignmentGateway {
    record EmbeddingTarget(
            String generation,
            ResourceId profileId,
            int profileRevision,
            String signature,
            int dimension) {}

    /** Durable scoped job/file facts; JSON is a WorkerAssignment source, never a signed URL. */
    String requireAttemptSource(
            ExecutionContext context,
            ResourceId jobId,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId fileObjectId,
            String jobType,
            int attempt,
            long fence);

    /** Includes current and required target generation from the durable migration state. */
    List<EmbeddingTarget> requiredTargets(ExecutionContext context);

    /** Active, approved EMBEDDING profile, including target profiles before cutover. */
    EmbeddingTarget requireTarget(
            ExecutionContext context, String generation, ResourceId profileId);

    /**
     * Durable immutable chunk aggregate + existing manifest references for Worker REEMBED/REINDEX.
     * Materialization happens before this database-only lookup, outside the caller transaction.
     */
    String requireRebuildArtifacts(
            ExecutionContext context, ResourceId versionId, ResourceId manifestId);

    boolean rebuildPending(ExecutionContext context, ResourceId manifestId, String generation);
}
