package com.zhuxing.cskb.ingestion.infrastructure.integration;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.application.gateway.MigrationKnowledge;
import com.zhuxing.cskb.knowledge.api.MigrationResources;
import java.util.List;

public final class KnowledgeMigrationAdapter implements MigrationKnowledge {
    private final MigrationResources resources;

    public KnowledgeMigrationAdapter(MigrationResources resources) {
        this.resources = resources;
    }

    public TenantState lockTenant(ExecutionContext c) {
        var s = resources.lockTenant(c);
        return new TenantState(s.generation(), s.profileId(), s.configRevision(), s.contentEpoch());
    }

    public void validateTarget(ExecutionContext c, String generation, ResourceId profile) {
        resources.validateTarget(c, generation, profile);
    }

    public void enableDualWrite(ExecutionContext c, String generation) {
        resources.enableDualWrite(c, generation);
    }

    public List<Rebuild> rebuildCandidates(
            ExecutionContext c, String generation, String after, int limit) {
        return resources.rebuildCandidates(c, generation, after, limit).stream()
                .map(
                        r ->
                                new Rebuild(
                                        r.documentId(),
                                        r.versionId(),
                                        r.manifestId(),
                                        r.assignmentJson()))
                .toList();
    }

    public Coverage scanCoverageAndEvaluate(
            ExecutionContext c, String generation, ResourceId profile) {
        var s = resources.scanCoverageAndEvaluate(c, generation, profile);
        return new Coverage(
                s.contentEpoch(),
                s.configRevision(),
                s.total(),
                s.ready(),
                s.evaluationReportRef(),
                s.evaluationPassed());
    }

    public void switchActive(
            ExecutionContext c,
            TenantState expected,
            String generation,
            ResourceId profile,
            String retained) {
        resources.switchActive(
                c,
                new MigrationResources.TenantState(
                        expected.generation(),
                        expected.profileId(),
                        expected.configRevision(),
                        expected.contentEpoch()),
                generation,
                profile,
                retained);
    }

    public void disableDualWrite(ExecutionContext c) {
        resources.disableDualWrite(c);
    }
}
