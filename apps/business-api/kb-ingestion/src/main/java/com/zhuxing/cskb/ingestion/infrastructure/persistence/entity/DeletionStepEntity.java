package com.zhuxing.cskb.ingestion.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.Instant;

@TableName("deletion_steps")
public class DeletionStepEntity {
    @TableId(type = IdType.INPUT)
    public String id;

    @TableField("created_at")
    public Instant createdAt;

    @TableField("tenant_id")
    public String tenantId;

    @TableField("updated_at")
    public Instant updatedAt;

    @TableField("row_version")
    public long rowVersion;

    @TableField("request_id")
    public String requestId;

    @TableField("step_key")
    public String stepKey;

    @TableField("target_ref")
    public String targetRef;

    @TableField("status")
    public String status;

    @TableField("attempt")
    public int attempt;

    @TableField("fencing_token")
    public long fencingToken;

    @TableField("lease_owner")
    public String leaseOwner;

    @TableField("lease_expires_at")
    public Instant leaseExpiresAt;

    @TableField("next_retry_at")
    public Instant nextRetryAt;

    @TableField("completed_at")
    public Instant completedAt;

    @TableField("result_hash")
    public String resultHash;

    @TableField("safe_error_code")
    public String safeErrorCode;
}
