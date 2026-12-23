package com.zhuxing.cskb.ingestion.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.Instant;

@TableName("ingest_jobs")
public class IngestJobEntity {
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

    @TableField("job_type")
    public String jobType;

    @TableField("document_id")
    public String documentId;

    @TableField("version_id")
    public String versionId;

    @TableField("manifest_id")
    public String manifestId;

    @TableField("status")
    public String status;

    @TableField("stage")
    public String stage;

    @TableField("progress_percent")
    public int progressPercent;

    @TableField("attempt")
    public int attempt;

    @TableField("max_attempts")
    public int maxAttempts;

    @TableField("fencing_token")
    public long fencingToken;

    @TableField("worker_id")
    public String workerId;

    @TableField("lease_expires_at")
    public Instant leaseExpiresAt;

    @TableField("next_retry_at")
    public Instant nextRetryAt;

    @TableField("started_at")
    public Instant startedAt;

    @TableField("finished_at")
    public Instant finishedAt;

    @TableField("input_snapshot_json")
    public String inputSnapshotJson;

    @TableField("result_summary_json")
    public String resultSummaryJson;

    @TableField("error_code")
    public String errorCode;

    @TableField("error_detail_ref")
    public String errorDetailRef;

    @TableField("idempotency_key")
    public String idempotencyKey;

    @TableField("trace_id")
    public String traceId;
}
