package com.zhuxing.cskb.knowledge.domain.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import java.util.List;

public interface ManifestRepository {
    Manifest find(ResourceId tenantId, ResourceId manifestId, boolean lock);

    void insert(ResourceId tenantId, Manifest manifest);

    void insertChunks(ResourceId tenantId, List<Chunk> chunks);

    int countChunks(ResourceId tenantId, ResourceId manifestId);

    void validated(ResourceId tenantId, ResourceId manifestId, int count);

    void retire(ResourceId tenantId, ResourceId manifestId);

    void activate(ResourceId tenantId, ResourceId manifestId);

    void activateVersion(
            ResourceId tenantId,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId manifestId,
            int chunkCount,
            Integer pageCount,
            long characters);
}
