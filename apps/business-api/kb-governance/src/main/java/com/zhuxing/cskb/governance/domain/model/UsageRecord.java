package com.zhuxing.cskb.governance.domain.model;

public record UsageRecord(
        String id,
        String callId,
        String memberId,
        String turnId,
        String jobId,
        String modelProfileId,
        String purpose,
        Long inputTokens,
        Long outputTokens,
        Long estimatedTokens,
        String chargeStatus,
        java.math.BigDecimal cost,
        String currency,
        long latencyMs,
        String providerRequestId,
        String status,
        PriceSnapshot price,
        String traceId) {}
