package com.zhuxing.cskb.knowledge.application.service;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.KbCapability;
import com.zhuxing.cskb.knowledge.api.KnowledgeDeletion;
import com.zhuxing.cskb.knowledge.application.gateway.DocumentMutationGateway;
import com.zhuxing.cskb.knowledge.application.gateway.EvidenceAuthorization;
import com.zhuxing.cskb.knowledge.domain.model.KnowledgeDeletionData;
import com.zhuxing.cskb.knowledge.domain.repository.DocumentRepository;
import com.zhuxing.cskb.knowledge.domain.repository.KnowledgeDeletionRepository;
import org.springframework.transaction.annotation.Transactional;

public class KnowledgeDeletionApplicationService implements KnowledgeDeletion {
    private final DocumentRepository documents;
    private final KnowledgeDeletionRepository deletion;
    private final EvidenceAuthorization authorization;
    private final DocumentMutationGateway mutations;

    public KnowledgeDeletionApplicationService(
            DocumentRepository documents,
            KnowledgeDeletionRepository deletion,
            EvidenceAuthorization authorization,
            DocumentMutationGateway mutations) {
        this.documents = documents;
        this.deletion = deletion;
        this.authorization = authorization;
        this.mutations = mutations;
    }

    private KnowledgeDeletionData.Scope scope(Scope scope) {
        if (scope == null) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        return KnowledgeDeletionData.Scope.valueOf(scope.name());
    }

    private KnowledgeDeletionData.Control lock(
            ResourceId tenantId, Scope scope, ResourceId resourceId) {
        documents.lockTenantForDeletion(tenantId);
        var first = deletion.control(tenantId, scope(scope), resourceId, false);
        require(first != null, ErrorCode.RESOURCE_UNAVAILABLE);
        deletion.lockKnowledgeBase(tenantId, first.kbId());
        var control = deletion.control(tenantId, scope(scope), resourceId, true);
        require(control != null, ErrorCode.RESOURCE_UNAVAILABLE);
        return control;
    }

    @Override
    @Transactional
    public Snapshot block(
            ResourceId tenantId,
            ResourceId memberId,
            Scope scope,
            ResourceId resourceId,
            long expectedRowVersion,
            ResourceId deletionRequestId) {
        require(expectedRowVersion >= 0 && deletionRequestId != null, ErrorCode.VALIDATION_ERROR);
        documents.tenant(tenantId, true);
        var control = lock(tenantId, scope, resourceId);
        authorization.requireKbRole(
                tenantId,
                memberId,
                control.kbId(),
                scope == Scope.KNOWLEDGE_BASE ? KbCapability.MANAGE_MEMBERS : KbCapability.EDIT);
        require(control.rowVersion() == expectedRowVersion, ErrorCode.VERSION_CONFLICT);
        require(
                !control.state().equals("DELETED") && !control.state().equals("DELETING"),
                ErrorCode.VERSION_CONFLICT);
        deletion.block(tenantId, scope(scope), resourceId, deletionRequestId);
        documents.bumpEpochs(tenantId);
        mutations.changed(
                tenantId,
                memberId,
                resourceId,
                scope == Scope.DOCUMENT ? "DOCUMENT_DELETION_BLOCKED" : "KB_DELETION_BLOCKED");
        return snapshot(tenantId, scope, resourceId);
    }

    @Override
    @Transactional
    public Snapshot replayBlock(
            ResourceId tenantId, Scope scope, ResourceId resourceId, ResourceId deletionRequestId) {
        require(deletionRequestId != null, ErrorCode.VALIDATION_ERROR);
        lock(tenantId, scope, resourceId);
        deletion.block(tenantId, scope(scope), resourceId, deletionRequestId);
        documents.bumpEpochs(tenantId);
        mutations.changed(
                tenantId,
                null,
                resourceId,
                scope == Scope.DOCUMENT ? "DOCUMENT_DELETION_REPLAYED" : "KB_DELETION_REPLAYED");
        return snapshot(tenantId, scope, resourceId);
    }

    @Override
    public Snapshot snapshot(ResourceId tenantId, Scope scope, ResourceId resourceId) {
        var control = deletion.control(tenantId, scope(scope), resourceId, false);
        require(
                control != null
                        && java.util.List.of("DELETING", "DELETED").contains(control.state()),
                ErrorCode.RESOURCE_UNAVAILABLE);
        var s = deletion.snapshot(tenantId, scope(scope), resourceId);
        return new Snapshot(
                s.kbId(),
                s.documentIds(),
                s.versionIds(),
                s.fileObjectIds(),
                s.artifactKeys(),
                s.builds().stream()
                        .map(
                                r ->
                                        new BuildRef(
                                                r.manifestId(),
                                                r.indexBuildId(),
                                                r.generation(),
                                                r.physicalIndexRef()))
                        .toList());
    }

    @Override
    @Transactional
    public void maskOwnedContent(ResourceId tenantId, Scope scope, ResourceId resourceId) {
        var control = lock(tenantId, scope, resourceId);
        require(
                java.util.List.of("DELETING", "DELETED").contains(control.state()),
                ErrorCode.VERSION_CONFLICT);
        deletion.mask(tenantId, scope(scope), resourceId);
        documents.bumpEpochs(tenantId);
    }

    @Override
    public boolean verifyMasked(ResourceId tenantId, Scope scope, ResourceId resourceId) {
        var control = deletion.control(tenantId, scope(scope), resourceId, false);
        return control != null
                && java.util.List.of("DELETING", "DELETED").contains(control.state())
                && deletion.verifyMasked(tenantId, scope(scope), resourceId);
    }

    @Override
    @Transactional
    public void tombstone(ResourceId tenantId, Scope scope, ResourceId resourceId) {
        var control = lock(tenantId, scope, resourceId);
        require(
                java.util.List.of("DELETING", "DELETED").contains(control.state())
                        && deletion.verifyMasked(tenantId, scope(scope), resourceId),
                ErrorCode.VERSION_CONFLICT);
        deletion.tombstone(tenantId, scope(scope), resourceId);
        documents.bumpEpochs(tenantId);
    }

    private static void require(boolean condition, ErrorCode code) {
        if (!condition) throw new BusinessException(code);
    }
}
