package com.zhuxing.cskb.governance.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("model_usage")
public class ModelUsageEntity {
    @TableId(value = "id", type = IdType.INPUT)
    public String id;

    @TableField("call_id")
    public String callId;

    @TableField("member_id")
    public String memberId;

    @TableField("turn_id")
    public String turnId;

    @TableField("job_id")
    public String jobId;

    @TableField("model_profile_id")
    public String modelProfileId;

    @TableField("purpose")
    public String purpose;

    @TableField("input_tokens")
    public Long inputTokens;

    @TableField("output_tokens")
    public Long outputTokens;

    @TableField("estimated_tokens")
    public Long estimatedTokens;

    @TableField("charge_status")
    public String chargeStatus;

    @TableField("cost")
    public java.math.BigDecimal cost;

    @TableField("currency")
    public String currency;

    @TableField("latency_ms")
    public long latencyMs;

    @TableField("provider_request_id")
    public String providerRequestId;

    @TableField("status")
    public String status;

    @TableField("price_snapshot_json")
    public String priceSnapshotJson;

    @TableField("trace_id")
    public String traceId;
}
