package com.zhuxing.cskb.knowledge.domain.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.KbMembership;

public interface KbMembershipRepository {
    boolean lockActiveTenant(ResourceId tenantId);

    boolean lockActiveKnowledgeBase(ResourceId tenantId, ResourceId knowledgeBaseId);

    boolean lockActiveMember(ResourceId tenantId, ResourceId memberId);

    KbMembership findForUpdate(ResourceId tenantId, ResourceId kbId, ResourceId memberId);

    int countActiveOwners(ResourceId tenantId, ResourceId kbId);

    void insert(KbMembership membership, ResourceId actorMemberId);

    void changeRole(KbMembership membership, ResourceId actorMemberId);

    void remove(ResourceId tenantId, ResourceId kbId, ResourceId memberId);

    void incrementTenantEpoch(ResourceId tenantId);

    void incrementAclAndTenantEpoch(ResourceId tenantId, ResourceId kbId, ResourceId actorMemberId);
}
