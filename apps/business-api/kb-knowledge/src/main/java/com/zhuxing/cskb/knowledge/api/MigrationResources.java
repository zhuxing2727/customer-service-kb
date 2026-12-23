package com.zhuxing.cskb.knowledge.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

/** Trusted migration boundary; quality evaluation must come from verifiable server evidence. */
public interface MigrationResources {
    record TenantState(
            String generation, ResourceId profileId, long configRevision, long contentEpoch) {}

    record Rebuild(
            ResourceId documentId,
            ResourceId versionId,
            ResourceId manifestId,
            String assignmentJson) {}

    record Coverage(
            long contentEpoch,
            long configRevision,
            long total,
            long ready,
            String evaluationReportRef,
            boolean evaluationPassed) {}

    TenantState lockTenant(ExecutionContext context);

    void validateTarget(ExecutionContext context, String generation, ResourceId profileId);

    void enableDualWrite(ExecutionContext context, String targetGeneration);

    List<Rebuild> rebuildCandidates(
            ExecutionContext context, String generation, String afterManifestId, int limit);

    Coverage scanCoverageAndEvaluate(
            ExecutionContext context, String generation, ResourceId profileId);

    void switchActive(
            ExecutionContext context,
            TenantState expected,
            String generation,
            ResourceId profileId,
            String retainedGeneration);

    void disableDualWrite(ExecutionContext context);
}
