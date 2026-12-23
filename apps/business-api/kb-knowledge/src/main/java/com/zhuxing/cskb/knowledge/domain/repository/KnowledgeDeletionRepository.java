package com.zhuxing.cskb.knowledge.domain.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.KnowledgeDeletionData.*;

public interface KnowledgeDeletionRepository {
    Control control(ResourceId tenantId, Scope scope, ResourceId resourceId, boolean lock);

    void lockKnowledgeBase(ResourceId tenantId, ResourceId kbId);

    Snapshot snapshot(ResourceId tenantId, Scope scope, ResourceId resourceId);

    void block(
            ResourceId tenantId, Scope scope, ResourceId resourceId, ResourceId deletionRequestId);

    void mask(ResourceId tenantId, Scope scope, ResourceId resourceId);

    boolean verifyMasked(ResourceId tenantId, Scope scope, ResourceId resourceId);

    void tombstone(ResourceId tenantId, Scope scope, ResourceId resourceId);
}
