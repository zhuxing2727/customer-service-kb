package com.zhuxing.cskb.common.context;

import java.util.Objects;

public record ExecutionContext(RequestContext request, TenantContext tenant) {
    public ExecutionContext {
        Objects.requireNonNull(request);
    }

    public ExecutionContext withTenant(TenantContext verified) {
        return new ExecutionContext(request, Objects.requireNonNull(verified));
    }
}
