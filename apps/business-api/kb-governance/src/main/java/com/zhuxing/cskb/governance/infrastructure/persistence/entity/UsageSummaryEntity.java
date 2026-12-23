package com.zhuxing.cskb.governance.infrastructure.persistence.entity;

import java.math.BigDecimal;

/** Aggregate projection, not a writable table mapping. */
public class UsageSummaryEntity {
    public String date;
    public String modelProfileId;
    public String purpose;
    public Long inputTokens;
    public Long outputTokens;
    public BigDecimal knownCost;
    public BigDecimal reservedUnknownCost;
    public long unknownCallCount;
    public String currency;
}
