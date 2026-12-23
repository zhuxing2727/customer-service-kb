package com.zhuxing.cskb.identity.domain.policy;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.identity.domain.model.TenantMember;

public final class MemberTransitionPolicy {
    public void requireVersion(TenantMember member, long expected, boolean requireActive) {
        if (member.version() != expected
                || (requireActive
                        ? !member.status().equals("ACTIVE")
                        : member.status().equals("DISABLED")))
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    public void requireInvitable(String status) {
        if ("ACTIVE".equals(status)) throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }
}
