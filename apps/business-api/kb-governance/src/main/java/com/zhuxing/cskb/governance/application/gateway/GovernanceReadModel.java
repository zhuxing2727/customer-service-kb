package com.zhuxing.cskb.governance.application.gateway;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.GovernanceAdministration.*;
import java.time.Instant;
import java.util.List;

public interface GovernanceReadModel {
    List<Usage> usage(
            TenantContext context, Instant from, Instant to, ResourceId profile, String purpose);

    AuditPage audits(TenantContext context, AuditFilter filter, String cursor);
}
