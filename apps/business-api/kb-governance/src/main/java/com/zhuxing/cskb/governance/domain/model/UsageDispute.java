package com.zhuxing.cskb.governance.domain.model;

/** Bounded reconciliation evidence, never prompt/response content. */
public record UsageDispute(
        String usageHash,
        String providerRequestId,
        String usageStatus,
        Long inputTokens,
        Long outputTokens,
        String observedAt) {}
