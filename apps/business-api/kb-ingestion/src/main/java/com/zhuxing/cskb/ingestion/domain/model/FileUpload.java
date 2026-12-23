package com.zhuxing.cskb.ingestion.domain.model;

import java.time.Instant;

public final class FileUpload {
    public String id;
    public Instant createdAt;
    public String tenantId;
    public Instant updatedAt;
    public long rowVersion;
    public String createdBy;
    public String updatedBy;
    public String kbId;
    public String uploadedBy;
    public String bucket;
    public String objectKey;
    public String objectVersion;
    public String originalName;
    public String declaredMime;
    public String detectedMime;
    public long expectedSize;
    public long actualSize;
    public String sha256;
    public String status;
    public Instant uploadExpiresAt;
    public Instant deletedAt;
    public String idempotencyKey;
}
