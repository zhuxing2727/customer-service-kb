package com.zhuxing.cskb.knowledge.domain.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

public interface KnowledgeControlRepository {
    record Control(
            String generation,
            String targetGeneration,
            ResourceId profileId,
            long configRevision,
            long contentEpoch,
            String status) {}

    record PublishedManifest(
            ResourceId documentId,
            ResourceId versionId,
            ResourceId manifestId,
            ResourceId fileObjectId,
            String parserSignature,
            String chunkSignature,
            String sourceSha256) {}

    record Coverage(long total, long ready) {}

    Control control(ResourceId tenantId, boolean lock);

    void target(ResourceId tenantId, String generation, long expectedRevision);

    void switchActive(
            ResourceId tenantId,
            Control expected,
            String generation,
            ResourceId profileId,
            String retainedGeneration);

    List<PublishedManifest> published(
            ResourceId tenantId, String generation, String afterManifestId, int limit);

    Coverage coverage(ResourceId tenantId, String generation, String signature, int dimension);

    List<ResourceId> chunkIds(ResourceId tenantId, ResourceId manifestId);

    PublishedManifest version(ResourceId tenantId, ResourceId versionId);
}
