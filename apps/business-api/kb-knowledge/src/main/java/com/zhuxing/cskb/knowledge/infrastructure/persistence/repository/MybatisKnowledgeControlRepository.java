package com.zhuxing.cskb.knowledge.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.repository.KnowledgeControlRepository;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.KnowledgeControlMapper;
import java.util.List;

public final class MybatisKnowledgeControlRepository implements KnowledgeControlRepository {
    private final KnowledgeControlMapper mapper;

    public MybatisKnowledgeControlRepository(KnowledgeControlMapper mapper) {
        this.mapper = mapper;
    }

    private String tenant(ResourceId id) {
        return DocumentPersistenceScope.require(id);
    }

    private ResourceId id(String value) {
        return value == null ? null : new ResourceId(value);
    }

    private void one(int changed) {
        if (changed != 1) throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    public Control control(ResourceId tenantId, boolean lock) {
        var row = mapper.control(tenant(tenantId), lock);
        return row == null
                ? null
                : new Control(
                        row.generation(),
                        row.targetGeneration(),
                        id(row.profileId()),
                        row.configRevision(),
                        row.contentEpoch(),
                        row.status());
    }

    public void target(ResourceId tenantId, String generation, long expectedRevision) {
        one(mapper.target(tenant(tenantId), generation, expectedRevision));
    }

    public void switchActive(
            ResourceId tenantId,
            Control expected,
            String generation,
            ResourceId profileId,
            String retainedGeneration) {
        var row =
                new KnowledgeControlMapper.ControlRow(
                        expected.generation(),
                        expected.targetGeneration(),
                        expected.profileId().value(),
                        expected.configRevision(),
                        expected.contentEpoch(),
                        expected.status());
        one(
                mapper.switchActive(
                        tenant(tenantId), row, generation, profileId.value(), retainedGeneration));
    }

    private PublishedManifest manifest(KnowledgeControlMapper.ManifestRow row) {
        return row == null
                ? null
                : new PublishedManifest(
                        id(row.documentId()),
                        id(row.versionId()),
                        id(row.manifestId()),
                        id(row.fileObjectId()),
                        row.parserSignature(),
                        row.chunkSignature(),
                        row.sourceSha256());
    }

    public List<PublishedManifest> published(
            ResourceId tenantId, String generation, String afterManifestId, int limit) {
        return mapper.published(tenant(tenantId), generation, afterManifestId, limit).stream()
                .map(this::manifest)
                .toList();
    }

    public Coverage coverage(
            ResourceId tenantId, String generation, String signature, int dimension) {
        var row = mapper.coverage(tenant(tenantId), generation, signature, dimension);
        return new Coverage(row.total(), row.ready());
    }

    public List<ResourceId> chunkIds(ResourceId tenantId, ResourceId manifestId) {
        return mapper.chunkIds(tenant(tenantId), manifestId.value()).stream()
                .map(ResourceId::new)
                .toList();
    }

    public PublishedManifest version(ResourceId tenantId, ResourceId versionId) {
        return manifest(mapper.version(tenant(tenantId), versionId.value()));
    }
}
