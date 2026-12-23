package com.zhuxing.cskb.governance.api;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

public interface GovernanceAdministration {
    record Quota(
            ResourceId quotaId,
            String scopeType,
            ResourceId scopeId,
            Instant periodStart,
            Instant periodEnd,
            long requestLimit,
            long tokenLimit,
            String costLimit,
            String reservedCost,
            String spentCost,
            long reservedTokens,
            long spentTokens,
            long spentRequests,
            int concurrencyLimit,
            String currency,
            long rowVersion) {}

    record QuotaUpdate(
            long requestLimit,
            long tokenLimit,
            String costLimit,
            int concurrencyLimit,
            long rowVersion) {}

    record Usage(
            String date,
            ResourceId modelProfileId,
            String purpose,
            Long inputTokens,
            Long outputTokens,
            String knownCost,
            String reservedUnknownCost,
            long unknownCallCount,
            String currency) {}

    record Audit(
            ResourceId auditId,
            String actorType,
            ResourceId actorMemberId,
            String action,
            String resourceType,
            ResourceId resourceId,
            String outcome,
            Instant occurredAt) {}

    record AuditFilter(
            Instant from,
            Instant to,
            String action,
            ResourceId actorMemberId,
            String resourceType,
            String outcome) {}

    record AuditPage(List<Audit> items, String nextCursor) {}

    List<Quota> quotas(TenantContext context, String billingPeriod);

    Quota updateQuota(TenantContext context, ResourceId quotaId, QuotaUpdate update);

    List<Usage> usage(
            TenantContext context,
            Instant from,
            Instant to,
            ResourceId modelProfileId,
            String purpose);

    AuditPage audits(TenantContext context, AuditFilter filter, String cursor);
}
