package com.zhuxing.cskb.common.context;

import com.zhuxing.cskb.common.id.ResourceId;
import java.util.Objects;

/** Issued only after membership/service-scope verification, never directly from an HTTP header. */
public record TenantContext(
        ResourceId tenantId, ResourceId memberId, java.util.List<String> permissions) {
    public TenantContext(ResourceId tenantId, ResourceId memberId) {
        this(tenantId, memberId, java.util.List.of());
    }

    public TenantContext {
        Objects.requireNonNull(tenantId);
        permissions = java.util.List.copyOf(permissions);
    }
}
