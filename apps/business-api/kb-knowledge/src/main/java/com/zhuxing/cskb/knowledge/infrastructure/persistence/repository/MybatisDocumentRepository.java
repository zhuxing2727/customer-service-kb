package com.zhuxing.cskb.knowledge.infrastructure.persistence.repository;

import static com.zhuxing.cskb.knowledge.infrastructure.persistence.repository.DocumentEntityConverter.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import com.zhuxing.cskb.knowledge.domain.repository.DocumentRepository;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.*;
import java.util.List;

public final class MybatisDocumentRepository implements DocumentRepository {
    private final DocumentMapper documents;
    private final DocumentVersionMapper versions;
    private final DocumentChunkMapper chunks;

    public MybatisDocumentRepository(
            DocumentMapper documents, DocumentVersionMapper versions, DocumentChunkMapper chunks) {
        this.documents = documents;
        this.versions = versions;
        this.chunks = chunks;
    }

    private String scope(ResourceId tenantId) {
        return DocumentPersistenceScope.require(tenantId);
    }

    private void one(int changed) {
        if (changed != 1) throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    @Override
    public void lockTenantForDeletion(ResourceId tenantId) {
        if (documents.lockTenant(scope(tenantId)) == null)
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
    }

    @Override
    public boolean activeMember(ResourceId tenantId, ResourceId memberId) {
        return documents.activeMember(scope(tenantId), memberId.value()) == 1;
    }

    @Override
    public TenantState tenant(ResourceId tenantId, boolean lock) {
        var row = lock ? documents.lockTenant(scope(tenantId)) : documents.tenant(scope(tenantId));
        if (row == null) throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        if (!row.status().equals("ACTIVE")) throw new BusinessException(ErrorCode.TENANT_SUSPENDED);
        return new TenantState(
                row.generation(),
                row.targetGeneration(),
                row.authzEpoch(),
                row.contentEpoch(),
                row.frozen());
    }

    @Override
    public void lockKnowledgeBase(ResourceId tenantId, ResourceId kbId) {
        if (documents.lockKnowledgeBase(scope(tenantId), kbId.value()) == null)
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
    }

    @Override
    public Document document(ResourceId tenantId, ResourceId documentId, boolean lock) {
        return DocumentEntityConverter.document(
                lock
                        ? documents.lock(scope(tenantId), documentId.value())
                        : documents.find(scope(tenantId), documentId.value()));
    }

    @Override
    public Version version(
            ResourceId tenantId, ResourceId documentId, ResourceId versionId, boolean lock) {
        return DocumentEntityConverter.version(
                lock
                        ? versions.lock(scope(tenantId), documentId.value(), versionId.value())
                        : versions.find(scope(tenantId), documentId.value(), versionId.value()));
    }

    @Override
    public Version versionForFile(ResourceId tenantId, ResourceId kbId, ResourceId fileObjectId) {
        return DocumentEntityConverter.version(
                versions.forFile(scope(tenantId), kbId.value(), fileObjectId.value()));
    }

    @Override
    public void insertDocument(ResourceId tenantId, ResourceId memberId, Document document) {
        one(documents.insertDocument(scope(tenantId), memberId.value(), entity(document)));
    }

    @Override
    public void insertVersion(ResourceId tenantId, ResourceId memberId, Version version) {
        one(versions.insertVersion(scope(tenantId), memberId.value(), entity(version)));
    }

    @Override
    public void advanceVersion(ResourceId tenantId, Document document, ResourceId memberId) {
        one(
                documents.advanceVersion(
                        scope(tenantId),
                        document.id().value(),
                        document.rowVersion(),
                        memberId.value()));
    }

    @Override
    public void change(
            ResourceId tenantId,
            ResourceId memberId,
            Document document,
            String title,
            String state) {
        one(
                documents.change(
                        scope(tenantId),
                        document.id().value(),
                        document.rowVersion(),
                        memberId.value(),
                        title,
                        state));
    }

    @Override
    public void publish(
            ResourceId tenantId, ResourceId memberId, Document document, ResourceId versionId) {
        one(
                documents.publish(
                        scope(tenantId),
                        document.id().value(),
                        document.rowVersion(),
                        memberId.value(),
                        versionId.value()));
    }

    @Override
    public void attachCurrentJob(
            ResourceId tenantId, ResourceId documentId, ResourceId versionId, ResourceId jobId) {
        one(
                versions.attachJob(
                        scope(tenantId), documentId.value(), versionId.value(), jobId.value()));
    }

    @Override
    public void bumpEpochs(ResourceId tenantId) {
        one(documents.bumpEpochs(scope(tenantId)));
    }

    @Override
    public CursorRow documentUpper(
            ResourceId tenantId, ResourceId kbId, boolean drafts, String status, String keyword) {
        var row = documents.upper(scope(tenantId), kbId.value(), drafts, status, keyword);
        return row == null ? null : new CursorRow(id(row.getId()), row.getCreatedAt());
    }

    @Override
    public List<Document> documents(
            ResourceId tenantId,
            ResourceId kbId,
            boolean drafts,
            String status,
            String keyword,
            PageRequest p) {
        return documents
                .list(
                        scope(tenantId),
                        kbId.value(),
                        drafts,
                        status,
                        keyword,
                        p.afterCreatedAt(),
                        p.afterId(),
                        p.upperCreatedAt(),
                        p.upperId(),
                        p.limit())
                .stream()
                .map(DocumentEntityConverter::document)
                .toList();
    }

    @Override
    public CursorRow versionUpper(
            ResourceId tenantId, ResourceId documentId, ResourceId visibleVersionId) {
        var row = versions.upper(scope(tenantId), documentId.value(), value(visibleVersionId));
        return row == null ? null : new CursorRow(id(row.getId()), row.getCreatedAt());
    }

    @Override
    public List<Version> versions(
            ResourceId tenantId,
            ResourceId documentId,
            ResourceId visibleVersionId,
            PageRequest p) {
        return versions
                .list(
                        scope(tenantId),
                        documentId.value(),
                        value(visibleVersionId),
                        p.afterCreatedAt(),
                        p.afterId(),
                        p.upperCreatedAt(),
                        p.upperId(),
                        p.limit())
                .stream()
                .map(DocumentEntityConverter::version)
                .toList();
    }

    @Override
    public CursorRow chunkUpper(ResourceId tenantId, ResourceId manifestId) {
        var row = chunks.upper(scope(tenantId), manifestId.value());
        return row == null ? null : new CursorRow(id(row.getId()), row.getCreatedAt());
    }

    @Override
    public List<Chunk> chunks(ResourceId tenantId, ResourceId manifestId, PageRequest p) {
        return chunks
                .list(
                        scope(tenantId),
                        manifestId.value(),
                        p.afterCreatedAt(),
                        p.afterId(),
                        p.upperCreatedAt(),
                        p.upperId(),
                        p.limit())
                .stream()
                .map(DocumentEntityConverter::chunk)
                .toList();
    }

    @Override
    public boolean hasDegradedChunks(ResourceId tenantId, ResourceId manifestId) {
        return chunks.degraded(scope(tenantId), manifestId.value()) > 0;
    }
}
