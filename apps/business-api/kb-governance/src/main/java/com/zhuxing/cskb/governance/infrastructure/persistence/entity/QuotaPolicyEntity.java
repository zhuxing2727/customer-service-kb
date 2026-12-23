package com.zhuxing.cskb.governance.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("quota_policies")
public class QuotaPolicyEntity {
    @TableId(value = "id", type = IdType.INPUT)
    public String id;

    @TableField("scope_type")
    public String scopeType;

    @TableField("scope_id")
    public String scopeId;

    @TableField("period_start")
    public java.time.Instant periodStart;

    @TableField("period_end")
    public java.time.Instant periodEnd;

    @TableField("request_limit")
    public long requestLimit;

    @TableField("token_limit")
    public long tokenLimit;

    @TableField("cost_limit")
    public java.math.BigDecimal costLimit;

    @TableField("reserved_cost")
    public java.math.BigDecimal reservedCost;

    @TableField("spent_cost")
    public java.math.BigDecimal spentCost;

    @TableField("reserved_tokens")
    public long reservedTokens;

    @TableField("spent_tokens")
    public long spentTokens;

    @TableField("reserved_requests")
    public long reservedRequests;

    @TableField("spent_requests")
    public long spentRequests;

    @TableField("concurrency_limit")
    public int concurrencyLimit;

    @TableField("currency")
    public String currency;

    @TableField("enabled")
    public boolean enabled;

    @TableField("row_version")
    public long rowVersion;
}
