package com.zhuxing.cskb.governance.domain.model;

public record QuotaAccount(
        String id,
        String scopeType,
        String scopeId,
        java.time.Instant periodStart,
        java.time.Instant periodEnd,
        long requestLimit,
        long tokenLimit,
        java.math.BigDecimal costLimit,
        java.math.BigDecimal reservedCost,
        java.math.BigDecimal spentCost,
        long reservedTokens,
        long spentTokens,
        long reservedRequests,
        long spentRequests,
        int concurrencyLimit,
        String currency,
        boolean enabled,
        long rowVersion) {}
