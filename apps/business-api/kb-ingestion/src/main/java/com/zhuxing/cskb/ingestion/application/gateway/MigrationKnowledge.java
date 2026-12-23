package com.zhuxing.cskb.ingestion.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

public interface MigrationKnowledge {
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

    /** Must count ALL currently published active manifests and verify a fixed evaluation set. */
    Coverage scanCoverageAndEvaluate(
            ExecutionContext context, String generation, ResourceId profileId);

    /**
     * Same tenant lock/transaction, CAS configRevision and contentEpoch; updates profile+generation
     * together.
     */
    void switchActive(
            ExecutionContext context,
            TenantState expected,
            String generation,
            ResourceId profileId,
            String retainedGeneration);

    void disableDualWrite(ExecutionContext context);
}
