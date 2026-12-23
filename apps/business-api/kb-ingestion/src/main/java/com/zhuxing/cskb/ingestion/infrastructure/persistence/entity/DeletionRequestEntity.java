package com.zhuxing.cskb.ingestion.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.Instant;

@TableName("deletion_requests")
public class DeletionRequestEntity {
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

    @TableField("created_by")
    public String createdBy;

    @TableField("updated_by")
    public String updatedBy;

    @TableField("request_key")
    public String requestKey;

    @TableField("resource_type")
    public String resourceType;

    @TableField("resource_id")
    public String resourceId;

    @TableField("requested_by")
    public String requestedBy;

    @TableField("reason_code")
    public String reasonCode;

    @TableField("status")
    public String status;

    @TableField("scope_snapshot_json")
    public String scopeSnapshotJson;

    @TableField("external_ledger_key")
    public String externalLedgerKey;

    @TableField("external_ledger_confirmed_at")
    public Instant externalLedgerConfirmedAt;

    @TableField("deadline_at")
    public Instant deadlineAt;

    @TableField("completed_at")
    public Instant completedAt;

    @TableField("trace_id")
    public String traceId;
}
