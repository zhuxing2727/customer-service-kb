package com.zhuxing.cskb.boot.security;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import java.util.Map;
import org.springframework.security.core.context.SecurityContextHolder;

public final class ServiceAccess {
    private ServiceAccess() {}

    @SuppressWarnings("unchecked")
    public static Map<String, Object> current() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Map<?, ?> claims))
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        return (Map<String, Object>) claims;
    }

    public static void requireResource(String name, String id) {
        if (!java.util.Objects.equals(current().get(name), id))
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
    }
}
