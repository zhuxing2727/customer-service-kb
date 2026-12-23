package com.zhuxing.cskb.knowledge.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;

public interface KnowledgeAuditGateway {
    void knowledgeBaseCreated(ResourceId tenantId, ResourceId actorMemberId, ResourceId kbId);

    void knowledgeBaseUpdated(ResourceId tenantId, ResourceId actorMemberId, ResourceId kbId);

    void memberRoleChanged(ResourceId tenantId, ResourceId actorMemberId, ResourceId kbId);

    void memberRevoked(ResourceId tenantId, ResourceId actorMemberId, ResourceId kbId);
}
