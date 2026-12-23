package com.zhuxing.cskb.governance.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("model_call_reservations")
public class ModelCallReservationEntity {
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

    @TableField("profile_revision")
    public int profileRevision;

    @TableField("purpose")
    public String purpose;

    @TableField("state")
    public String state;

    @TableField("quota_allocations_json")
    public String quotaAllocationsJson;

    @TableField("reserved_tokens")
    public long reservedTokens;

    @TableField("reserved_cost")
    public java.math.BigDecimal reservedCost;

    @TableField("actual_cost")
    public java.math.BigDecimal actualCost;

    @TableField("currency")
    public String currency;

    @TableField("max_output_tokens")
    public Integer maxOutputTokens;

    @TableField("provider_request_id")
    public String providerRequestId;

    @TableField("dispatch_started_at")
    public java.time.Instant dispatchStartedAt;

    @TableField("settled_at")
    public java.time.Instant settledAt;

    @TableField("next_reconcile_at")
    public java.time.Instant nextReconcileAt;

    @TableField("reservation_expires_at")
    public java.time.Instant reservationExpiresAt;

    @TableField("usage_hash")
    public String usageHash;

    @TableField("price_snapshot_json")
    public String priceSnapshotJson;

    @TableField("request_units")
    public long requestUnits;

    @TableField("row_version")
    public long rowVersion;
}
