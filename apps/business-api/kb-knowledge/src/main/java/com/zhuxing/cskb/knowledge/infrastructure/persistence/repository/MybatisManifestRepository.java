package com.zhuxing.cskb.knowledge.infrastructure.persistence.repository;

import static com.zhuxing.cskb.knowledge.infrastructure.persistence.repository.DocumentEntityConverter.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import com.zhuxing.cskb.knowledge.domain.repository.ManifestRepository;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.*;
import java.util.List;

public final class MybatisManifestRepository implements ManifestRepository {
    private final DocumentManifestMapper manifests;
    private final DocumentChunkMapper chunks;
    private final DocumentVersionMapper versions;

    public MybatisManifestRepository(
            DocumentManifestMapper manifests,
            DocumentChunkMapper chunks,
            DocumentVersionMapper versions) {
        this.manifests = manifests;
        this.chunks = chunks;
        this.versions = versions;
    }

    private String scope(ResourceId tenantId) {
        return DocumentPersistenceScope.require(tenantId);
    }

    private void one(int changed) {
        if (changed != 1) throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    @Override
    public Manifest find(ResourceId tenantId, ResourceId manifestId, boolean lock) {
        return manifest(
                lock
                        ? manifests.lock(scope(tenantId), manifestId.value())
                        : manifests.find(scope(tenantId), manifestId.value()));
    }

    @Override
    public void insert(ResourceId tenantId, Manifest manifest) {
        one(manifests.insertManifest(scope(tenantId), entity(manifest)));
    }

    @Override
    public void insertChunks(ResourceId tenantId, List<Chunk> values) {
        String tenant = scope(tenantId);
        for (int start = 0; start < values.size(); start += 100) {
            var batch =
                    values.subList(start, Math.min(start + 100, values.size())).stream()
                            .map(DocumentEntityConverter::entity)
                            .toList();
            if (chunks.insertBatch(tenant, batch) != batch.size())
                throw new IllegalStateException("CHUNK_IMPORT_COUNT_MISMATCH");
        }
    }

    @Override
    public int countChunks(ResourceId tenantId, ResourceId manifestId) {
        return chunks.count(scope(tenantId), manifestId.value());
    }

    @Override
    public void validated(ResourceId tenantId, ResourceId manifestId, int count) {
        one(manifests.validated(scope(tenantId), manifestId.value(), count));
    }

    @Override
    public void retire(ResourceId tenantId, ResourceId manifestId) {
        one(manifests.retire(scope(tenantId), manifestId.value()));
    }

    @Override
    public void activate(ResourceId tenantId, ResourceId manifestId) {
        one(manifests.activate(scope(tenantId), manifestId.value()));
    }

    @Override
    public void activateVersion(
            ResourceId tenantId,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId manifestId,
            int chunkCount,
            Integer pageCount,
            long characters) {
        one(
                versions.activateManifest(
                        scope(tenantId),
                        documentId.value(),
                        versionId.value(),
                        manifestId.value(),
                        chunkCount,
                        pageCount,
                        characters));
    }
}
