package com.zhuxing.cskb.ingestion.domain.model;

import java.time.Instant;

public final class EmbeddingMigration {
    public String id;
    public Instant createdAt;
    public String tenantId;
    public Instant updatedAt;
    public long rowVersion;
    public String createdBy;
    public String updatedBy;
    public String sourceGeneration;
    public String targetGeneration;
    public String sourceProfileId;
    public String targetProfileId;
    public String status;
    public long configRevision;
    public long coverageWatermark;
    public long totalManifests;
    public long readyManifests;
    public String evaluationReportRef;
    public Instant rollbackUntil;
    public String failureCode;
}
