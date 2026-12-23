package com.zhuxing.cskb.governance.application.gateway;

import com.zhuxing.cskb.common.context.TenantContext;

/** Adapter must check the authenticated tenant and refresh authority for administration. */
public interface GovernanceAccess {
    void requireTenant(TenantContext context);

    void requirePermission(TenantContext context, String permission);
}
