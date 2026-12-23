package com.zhuxing.cskb.ingestion.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.Instant;

@TableName("embedding_migrations")
public class EmbeddingMigrationEntity {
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

    @TableField("source_generation")
    public String sourceGeneration;

    @TableField("target_generation")
    public String targetGeneration;

    @TableField("source_profile_id")
    public String sourceProfileId;

    @TableField("target_profile_id")
    public String targetProfileId;

    @TableField("status")
    public String status;

    @TableField("config_revision")
    public long configRevision;

    @TableField("coverage_watermark")
    public long coverageWatermark;

    @TableField("total_manifests")
    public long totalManifests;

    @TableField("ready_manifests")
    public long readyManifests;

    @TableField("evaluation_report_ref")
    public String evaluationReportRef;

    @TableField("rollback_until")
    public Instant rollbackUntil;

    @TableField("failure_code")
    public String failureCode;
}
