package com.zhuxing.cskb.ingestion.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.Instant;

@TableName("file_objects")
public class FileUploadEntity {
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

    @TableField("kb_id")
    public String kbId;

    @TableField("uploaded_by")
    public String uploadedBy;

    @TableField("bucket")
    public String bucket;

    @TableField("object_key")
    public String objectKey;

    @TableField("object_version")
    public String objectVersion;

    @TableField("original_name")
    public String originalName;

    @TableField("declared_mime")
    public String declaredMime;

    @TableField("detected_mime")
    public String detectedMime;

    @TableField("expected_size")
    public long expectedSize;

    @TableField("actual_size")
    public long actualSize;

    @TableField("sha256")
    public String sha256;

    @TableField("status")
    public String status;

    @TableField("upload_expires_at")
    public Instant uploadExpiresAt;

    @TableField("deleted_at")
    public Instant deletedAt;

    @TableField("idempotency_key")
    public String idempotencyKey;
}
