package com.zhuxing.cskb.identity.domain.policy;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;

public final class TenantAdminPolicy {
    public void requireRetainedAdministrator(
            boolean wasAdmin, boolean willBeAdmin, int activeAdmins) {
        if (wasAdmin && !willBeAdmin && activeAdmins <= 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }
}
