package com.zhuxing.cskb.ingestion.domain.model;

import java.time.Instant;

public final class DeletionStep {
    public String id;
    public Instant createdAt;
    public String tenantId;
    public Instant updatedAt;
    public long rowVersion;
    public String requestId;
    public String stepKey;
    public String targetRef;
    public String status;
    public int attempt;
    public long fencingToken;
    public String leaseOwner;
    public Instant leaseExpiresAt;
    public Instant nextRetryAt;
    public Instant completedAt;
    public String resultHash;
    public String safeErrorCode;
}
