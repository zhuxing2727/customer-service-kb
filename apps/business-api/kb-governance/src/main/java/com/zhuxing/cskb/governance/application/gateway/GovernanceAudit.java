package com.zhuxing.cskb.governance.application.gateway;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;

public interface GovernanceAudit {
    void append(TenantContext context, String action, String resourceType, ResourceId resourceId);
}
