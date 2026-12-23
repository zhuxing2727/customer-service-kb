package com.zhuxing.cskb.knowledge.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.MigrationResources;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeAssignmentGateway;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeMigrationEvaluation;
import com.zhuxing.cskb.knowledge.domain.repository.KnowledgeControlRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(propagation = Propagation.MANDATORY)
public class MigrationResourcesApplicationService implements MigrationResources {
    private final KnowledgeControlRepository repository;
    private final KnowledgeAssignmentGateway assignments;
    private final KnowledgeMigrationEvaluation evaluation;
    private final ObjectMapper json;

    public MigrationResourcesApplicationService(
            KnowledgeControlRepository repository,
            KnowledgeAssignmentGateway assignments,
            KnowledgeMigrationEvaluation evaluation,
            ObjectMapper json) {
        this.repository = repository;
        this.assignments = assignments;
        this.evaluation = evaluation;
        this.json = json;
    }

    private KnowledgeControlRepository.Control control(ExecutionContext context, boolean lock) {
        var state = repository.control(context.tenant().tenantId(), lock);
        require(state != null && state.status().equals("ACTIVE") && state.profileId() != null);
        return state;
    }

    public TenantState lockTenant(ExecutionContext context) {
        var state = control(context, true);
        return new TenantState(
                state.generation(),
                state.profileId(),
                state.configRevision(),
                state.contentEpoch());
    }

    public void validateTarget(ExecutionContext context, String generation, ResourceId profileId) {
        require(
                generation != null
                        && generation.matches("[A-Za-z0-9_-]{1,64}")
                        && profileId != null);
        var target = assignments.requireTarget(context, generation, profileId);
        require(
                target != null
                        && generation.equals(target.generation())
                        && profileId.equals(target.profileId())
                        && target.dimension() > 0
                        && target.profileRevision() > 0
                        && target.signature() != null
                        && target.signature().matches("[a-f0-9]{64}"));
    }

    public void enableDualWrite(ExecutionContext context, String targetGeneration) {
        var state = control(context, true);
        require(
                targetGeneration != null
                        && targetGeneration.matches("[A-Za-z0-9_-]{1,64}")
                        && !targetGeneration.equals(state.generation())
                        && (state.targetGeneration() == null
                                || state.targetGeneration().equals(targetGeneration)));
        repository.target(context.tenant().tenantId(), targetGeneration, state.configRevision());
    }

    public List<Rebuild> rebuildCandidates(
            ExecutionContext context, String generation, String afterManifestId, int limit) {
        var state = control(context, true);
        require(
                limit >= 1
                        && limit <= 100
                        && generation != null
                        && (generation.equals(state.generation())
                                || generation.equals(state.targetGeneration())));
        if (afterManifestId != null) new ResourceId(afterManifestId);
        var result = new ArrayList<Rebuild>();
        for (var row :
                repository.published(
                        context.tenant().tenantId(), generation, afterManifestId, limit)) {
            if (assignments.rebuildPending(context, row.manifestId(), generation)) continue;
            var snapshot =
                    json.createObjectNode()
                            .put("schemaVersion", 1)
                            .put("documentId", row.documentId().value())
                            .put("versionId", row.versionId().value())
                            .put("manifestId", row.manifestId().value())
                            .put("sourceSha256", row.sourceSha256())
                            .put("parserSignature", row.parserSignature())
                            .put("chunkSignature", row.chunkSignature())
                            .put("desiredGeneration", generation);
            result.add(
                    new Rebuild(
                            row.documentId(),
                            row.versionId(),
                            row.manifestId(),
                            snapshot.toString()));
        }
        return List.copyOf(result);
    }

    @Transactional(propagation = Propagation.NEVER)
    public Coverage scanCoverageAndEvaluate(
            ExecutionContext context, String generation, ResourceId profileId) {
        validateTarget(context, generation, profileId);
        var before = control(context, false);
        require(
                generation.equals(before.generation())
                        || generation.equals(before.targetGeneration()));
        var target = assignments.requireTarget(context, generation, profileId);
        var counts =
                repository.coverage(
                        context.tenant().tenantId(),
                        generation,
                        target.signature(),
                        target.dimension());
        var report =
                evaluation.evaluate(
                        context,
                        generation,
                        profileId,
                        before.configRevision(),
                        before.contentEpoch(),
                        counts.total(),
                        counts.ready());
        var after = control(context, false);
        require(before.equals(after));
        return new Coverage(
                before.contentEpoch(),
                before.configRevision(),
                counts.total(),
                counts.ready(),
                report.reportRef(),
                report.passed()
                        && report.reportRef() != null
                        && !report.reportRef().isBlank()
                        && counts.total() == counts.ready());
    }

    public void switchActive(
            ExecutionContext context,
            TenantState expected,
            String generation,
            ResourceId profileId,
            String retainedGeneration) {
        require(expected != null);
        var locked = control(context, true);
        require(
                expected.generation().equals(locked.generation())
                        && Objects.equals(expected.profileId(), locked.profileId())
                        && expected.configRevision() == locked.configRevision()
                        && expected.contentEpoch() == locked.contentEpoch()
                        && Objects.equals(generation, locked.targetGeneration())
                        && expected.generation().equals(retainedGeneration));
        validateTarget(context, generation, profileId);
        var target = assignments.requireTarget(context, generation, profileId);
        var counts =
                repository.coverage(
                        context.tenant().tenantId(),
                        generation,
                        target.signature(),
                        target.dimension());
        require(counts.total() == counts.ready());
        repository.switchActive(
                context.tenant().tenantId(), locked, generation, profileId, retainedGeneration);
    }

    public void disableDualWrite(ExecutionContext context) {
        var state = control(context, true);
        repository.target(context.tenant().tenantId(), null, state.configRevision());
    }

    private static void require(boolean accepted) {
        if (!accepted) throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }
}
