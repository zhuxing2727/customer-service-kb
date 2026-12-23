package com.zhuxing.cskb.ingestion.domain.model;

import java.time.Instant;

public final class IngestJob {
    public String id;
    public Instant createdAt;
    public String tenantId;
    public Instant updatedAt;
    public long rowVersion;
    public String createdBy;
    public String updatedBy;
    public String jobType;
    public String documentId;
    public String versionId;
    public String manifestId;
    public String status;
    public String stage;
    public int progressPercent;
    public int attempt;
    public int maxAttempts;
    public long fencingToken;
    public String workerId;
    public Instant leaseExpiresAt;
    public Instant nextRetryAt;
    public Instant startedAt;
    public Instant finishedAt;
    public String inputSnapshotJson;
    public String resultSummaryJson;
    public String errorCode;
    public String errorDetailRef;
    public String idempotencyKey;
    public String traceId;
}
