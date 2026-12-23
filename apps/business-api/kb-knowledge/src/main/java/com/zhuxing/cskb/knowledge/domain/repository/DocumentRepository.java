package com.zhuxing.cskb.knowledge.domain.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import java.util.List;

public interface DocumentRepository {
    void lockTenantForDeletion(ResourceId tenantId);

    boolean activeMember(ResourceId tenantId, ResourceId memberId);

    TenantState tenant(ResourceId tenantId, boolean lock);

    void lockKnowledgeBase(ResourceId tenantId, ResourceId kbId);

    Document document(ResourceId tenantId, ResourceId documentId, boolean lock);

    Version version(ResourceId tenantId, ResourceId documentId, ResourceId versionId, boolean lock);

    Version versionForFile(ResourceId tenantId, ResourceId kbId, ResourceId fileObjectId);

    void insertDocument(ResourceId tenantId, ResourceId memberId, Document document);

    void insertVersion(ResourceId tenantId, ResourceId memberId, Version version);

    void advanceVersion(ResourceId tenantId, Document document, ResourceId memberId);

    void change(
            ResourceId tenantId,
            ResourceId memberId,
            Document document,
            String title,
            String state);

    void publish(ResourceId tenantId, ResourceId memberId, Document document, ResourceId versionId);

    void attachCurrentJob(
            ResourceId tenantId, ResourceId documentId, ResourceId versionId, ResourceId jobId);

    void bumpEpochs(ResourceId tenantId);

    CursorRow documentUpper(
            ResourceId tenantId, ResourceId kbId, boolean drafts, String status, String keyword);

    List<Document> documents(
            ResourceId tenantId,
            ResourceId kbId,
            boolean drafts,
            String status,
            String keyword,
            PageRequest page);

    CursorRow versionUpper(ResourceId tenantId, ResourceId documentId, ResourceId visibleVersionId);

    List<Version> versions(
            ResourceId tenantId,
            ResourceId documentId,
            ResourceId visibleVersionId,
            PageRequest page);

    CursorRow chunkUpper(ResourceId tenantId, ResourceId manifestId);

    List<Chunk> chunks(ResourceId tenantId, ResourceId manifestId, PageRequest page);

    boolean hasDegradedChunks(ResourceId tenantId, ResourceId manifestId);
}
