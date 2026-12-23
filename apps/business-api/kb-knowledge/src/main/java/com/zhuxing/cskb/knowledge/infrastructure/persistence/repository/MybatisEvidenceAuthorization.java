package com.zhuxing.cskb.knowledge.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.KbAccess;
import com.zhuxing.cskb.knowledge.api.KbCapability;
import com.zhuxing.cskb.knowledge.application.gateway.EvidenceAuthorization;
import com.zhuxing.cskb.knowledge.domain.model.KbRole;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.KbMemberMapper;

public final class MybatisEvidenceAuthorization implements EvidenceAuthorization {
    private final KbMemberMapper mapper;

    public MybatisEvidenceAuthorization(KbMemberMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public KbAccess requireKbRole(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId kbId,
            KbCapability minimumCapability) {
        String storedRole =
                mapper.findActiveRoleForAuthorization(
                        tenantId.value(), memberId.value(), kbId.value());
        if (storedRole == null) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        KbRole role;
        try {
            role = KbRole.valueOf(storedRole);
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        if (!role.permits(KbRole.Capability.valueOf(minimumCapability.name()))) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        return KbAccess.valueOf(role.name());
    }
}
