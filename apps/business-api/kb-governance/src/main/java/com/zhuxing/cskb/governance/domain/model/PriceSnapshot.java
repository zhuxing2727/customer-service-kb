package com.zhuxing.cskb.governance.domain.model;

public record PriceSnapshot(
        int schemaVersion,
        String configSignature,
        String pricingRevision,
        String currency,
        java.math.BigDecimal inputPerMillion,
        java.math.BigDecimal outputPerMillion,
        long estimatedInputTokens) {}
