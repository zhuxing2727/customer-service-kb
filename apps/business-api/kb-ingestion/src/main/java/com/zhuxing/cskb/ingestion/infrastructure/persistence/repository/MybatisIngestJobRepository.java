package com.zhuxing.cskb.ingestion.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.ingestion.domain.model.IngestJob;
import com.zhuxing.cskb.ingestion.domain.repository.IngestJobRepository;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.entity.IngestJobEntity;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper.IngestJobMapper;
import java.time.Instant;
import java.util.List;

public final class MybatisIngestJobRepository implements IngestJobRepository {
    private final IngestJobMapper mapper;

    public MybatisIngestJobRepository(IngestJobMapper mapper) {
        this.mapper = mapper;
    }

    public IngestJob succeededIngest(String tenantId, String versionId, String manifestId) {
        return domain(mapper.succeededIngest(tenantId, versionId, manifestId));
    }

    public boolean rebuildPending(String tenantId, String manifestId, String generation) {
        return mapper.rebuildPending(tenantId, manifestId, generation) > 0;
    }

    public IngestJob find(String tenantId, String id) {
        return domain(mapper.find(tenantId, id));
    }

    public IngestJob lock(String tenantId, String id) {
        return domain(mapper.lock(tenantId, id));
    }

    public void insert(IngestJob row) {
        if (mapper.insertRecord(entity(row)) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    public void save(IngestJob row) {
        if (mapper.updateRecord(entity(row)) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        row.rowVersion++;
    }

    public List<IngestJob> recoverable(String tenantId, Instant now, int limit) {
        return mapper.recoverable(tenantId, now, limit).stream().map(this::domain).toList();
    }

    public void cancelDocuments(String tenantId, List<String> documentIds) {
        if (!documentIds.isEmpty()) mapper.cancelDocumentJobs(tenantId, documentIds);
    }

    public boolean acceptCompletionFence(
            String tenantId, String id, int attempt, long fence, String worker, Instant now) {
        return mapper.acceptCompletionFence(tenantId, id, attempt, fence, worker, now) == 1;
    }

    public List<IngestJob> validationDue(String tenantId, Instant now, int limit) {
        return mapper.validationDue(tenantId, now, limit).stream().map(this::domain).toList();
    }

    private IngestJob domain(IngestJobEntity e) {
        if (e == null) return null;
        var d = new IngestJob();
        d.id = e.id;
        d.createdAt = e.createdAt;
        d.tenantId = e.tenantId;
        d.updatedAt = e.updatedAt;
        d.rowVersion = e.rowVersion;
        d.createdBy = e.createdBy;
        d.updatedBy = e.updatedBy;
        d.jobType = e.jobType;
        d.documentId = e.documentId;
        d.versionId = e.versionId;
        d.manifestId = e.manifestId;
        d.status = e.status;
        d.stage = e.stage;
        d.progressPercent = e.progressPercent;
        d.attempt = e.attempt;
        d.maxAttempts = e.maxAttempts;
        d.fencingToken = e.fencingToken;
        d.workerId = e.workerId;
        d.leaseExpiresAt = e.leaseExpiresAt;
        d.nextRetryAt = e.nextRetryAt;
        d.startedAt = e.startedAt;
        d.finishedAt = e.finishedAt;
        d.inputSnapshotJson = e.inputSnapshotJson;
        d.resultSummaryJson = e.resultSummaryJson;
        d.errorCode = e.errorCode;
        d.errorDetailRef = e.errorDetailRef;
        d.idempotencyKey = e.idempotencyKey;
        d.traceId = e.traceId;
        return d;
    }

    private IngestJobEntity entity(IngestJob d) {
        var e = new IngestJobEntity();
        e.id = d.id;
        e.createdAt = d.createdAt;
        e.tenantId = d.tenantId;
        e.updatedAt = d.updatedAt;
        e.rowVersion = d.rowVersion;
        e.createdBy = d.createdBy;
        e.updatedBy = d.updatedBy;
        e.jobType = d.jobType;
        e.documentId = d.documentId;
        e.versionId = d.versionId;
        e.manifestId = d.manifestId;
        e.status = d.status;
        e.stage = d.stage;
        e.progressPercent = d.progressPercent;
        e.attempt = d.attempt;
        e.maxAttempts = d.maxAttempts;
        e.fencingToken = d.fencingToken;
        e.workerId = d.workerId;
        e.leaseExpiresAt = d.leaseExpiresAt;
        e.nextRetryAt = d.nextRetryAt;
        e.startedAt = d.startedAt;
        e.finishedAt = d.finishedAt;
        e.inputSnapshotJson = d.inputSnapshotJson;
        e.resultSummaryJson = d.resultSummaryJson;
        e.errorCode = d.errorCode;
        e.errorDetailRef = d.errorDetailRef;
        e.idempotencyKey = d.idempotencyKey;
        e.traceId = d.traceId;
        return e;
    }
}
