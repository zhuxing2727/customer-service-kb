package com.zhuxing.cskb.governance.domain.model;

public record QuotaAllocation(
        int schemaVersion, String tenantQuotaId, String memberQuotaId, UsageDispute dispute) {
    public QuotaAllocation(int schemaVersion, String tenantQuotaId, String memberQuotaId) {
        this(schemaVersion, tenantQuotaId, memberQuotaId, null);
    }
}
