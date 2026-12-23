package com.zhuxing.cskb.ingestion.domain.model;

import java.time.Instant;

public final class DeletionRequest {
    public String id;
    public Instant createdAt;
    public String tenantId;
    public Instant updatedAt;
    public long rowVersion;
    public String createdBy;
    public String updatedBy;
    public String requestKey;
    public String resourceType;
    public String resourceId;
    public String requestedBy;
    public String reasonCode;
    public String status;
    public String scopeSnapshotJson;
    public String externalLedgerKey;
    public Instant externalLedgerConfirmedAt;
    public Instant deadlineAt;
    public Instant completedAt;
    public String traceId;
}
