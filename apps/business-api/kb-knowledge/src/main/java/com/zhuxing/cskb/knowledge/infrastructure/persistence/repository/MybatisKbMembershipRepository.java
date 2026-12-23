package com.zhuxing.cskb.knowledge.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.KbMembership;
import com.zhuxing.cskb.knowledge.domain.model.KbRole;
import com.zhuxing.cskb.knowledge.domain.repository.KbMembershipRepository;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.KbMemberMapper;

public final class MybatisKbMembershipRepository implements KbMembershipRepository {
    private final KbMemberMapper mapper;
    private final IdGenerator ids;

    public MybatisKbMembershipRepository(KbMemberMapper mapper, IdGenerator ids) {
        this.mapper = mapper;
        this.ids = ids;
    }

    @Override
    public boolean lockActiveTenant(ResourceId tenantId) {
        return mapper.lockActiveTenant(tenantId.value()) == 1;
    }

    @Override
    public boolean lockActiveKnowledgeBase(ResourceId tenantId, ResourceId knowledgeBaseId) {
        return mapper.lockActiveKnowledgeBase(tenantId.value(), knowledgeBaseId.value()) == 1;
    }

    @Override
    public boolean lockActiveMember(ResourceId tenantId, ResourceId memberId) {
        return mapper.lockActiveMember(tenantId.value(), memberId.value()) == 1;
    }

    @Override
    public KbMembership findForUpdate(ResourceId tenantId, ResourceId kbId, ResourceId memberId) {
        var entity = mapper.findForUpdate(tenantId.value(), kbId.value(), memberId.value());
        if (entity == null) {
            return null;
        }
        return new KbMembership(
                tenantId, kbId, memberId, KbRole.valueOf(entity.getRole()), entity.getRowVersion());
    }

    @Override
    public int countActiveOwners(ResourceId tenantId, ResourceId kbId) {
        return mapper.countActiveOwners(tenantId.value(), kbId.value());
    }

    @Override
    public void insert(KbMembership membership, ResourceId actorMemberId) {
        int inserted =
                mapper.insertMembership(
                        ids.next().value(),
                        membership.knowledgeBaseId().value(),
                        membership.memberId().value(),
                        membership.role().name(),
                        actorMemberId.value());
        if (inserted != 1) {
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        }
    }

    @Override
    public void changeRole(KbMembership membership, ResourceId actorMemberId) {
        int changed =
                mapper.changeRole(
                        membership.tenantId().value(),
                        membership.knowledgeBaseId().value(),
                        membership.memberId().value(),
                        membership.role().name(),
                        actorMemberId.value(),
                        membership.rowVersion());
        if (changed != 1) {
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        }
    }

    @Override
    public void remove(ResourceId tenantId, ResourceId kbId, ResourceId memberId) {
        if (mapper.deleteMembership(tenantId.value(), kbId.value(), memberId.value()) != 1) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
    }

    @Override
    public void incrementTenantEpoch(ResourceId tenantId) {
        if (mapper.incrementTenantEpoch(tenantId.value()) != 1) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
    }

    @Override
    public void incrementAclAndTenantEpoch(
            ResourceId tenantId, ResourceId kbId, ResourceId actorMemberId) {
        if (mapper.incrementKnowledgeBaseAcl(tenantId.value(), kbId.value(), actorMemberId.value())
                != 1) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        incrementTenantEpoch(tenantId);
    }
}
