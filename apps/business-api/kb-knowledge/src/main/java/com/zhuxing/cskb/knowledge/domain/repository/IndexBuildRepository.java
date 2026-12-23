package com.zhuxing.cskb.knowledge.domain.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import java.util.List;

public interface IndexBuildRepository {
    Build find(ResourceId tenantId, ResourceId buildId, boolean lock);

    void insert(ResourceId tenantId, Build build);

    void retireActive(
            ResourceId tenantId,
            ResourceId manifestId,
            String generation,
            ResourceId exceptBuildId);

    void retireManifestActive(ResourceId tenantId, ResourceId manifestId);

    void activate(ResourceId tenantId, Build build);

    boolean active(ResourceId tenantId, ResourceId manifestId, String generation);

    boolean generationReady(ResourceId tenantId, String generation);

    List<Evidence> historicalCandidates(
            ResourceId tenantId, ResourceId memberId, List<EvidenceTuple> sources);

    List<Evidence> authoritativeCandidates(
            ResourceId tenantId,
            ResourceId memberId,
            String generation,
            List<EvidenceTuple> candidates);
}
