package com.zhuxing.cskb.boot.security;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;

public final class TenantAccess {
    private TenantAccess() {}

    public static TenantContext current() {
        return ExecutionContexts.requireTenant();
    }

    public static void requirePermission(String permission) {
        if (!current().permissions().contains(permission))
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
    }
}
