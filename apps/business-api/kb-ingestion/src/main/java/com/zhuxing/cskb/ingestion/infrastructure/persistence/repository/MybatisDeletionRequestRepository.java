package com.zhuxing.cskb.ingestion.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.ingestion.domain.model.DeletionRequest;
import com.zhuxing.cskb.ingestion.domain.repository.DeletionRequestRepository;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.entity.DeletionRequestEntity;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper.DeletionRequestMapper;
import java.time.Instant;
import java.util.List;

public final class MybatisDeletionRequestRepository implements DeletionRequestRepository {
    private final DeletionRequestMapper mapper;

    public MybatisDeletionRequestRepository(DeletionRequestMapper mapper) {
        this.mapper = mapper;
    }

    public DeletionRequest find(String tenantId, String id) {
        return domain(mapper.find(tenantId, id));
    }

    public DeletionRequest lock(String tenantId, String id) {
        return domain(mapper.lock(tenantId, id));
    }

    public void insert(DeletionRequest row) {
        if (mapper.insertRecord(entity(row)) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    public void save(DeletionRequest row) {
        if (mapper.updateRecord(entity(row)) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        row.rowVersion++;
    }

    public List<DeletionRequest> due(String tenantId, Instant now, int limit) {
        return mapper.due(tenantId, now, limit).stream().map(this::domain).toList();
    }

    private DeletionRequest domain(DeletionRequestEntity e) {
        if (e == null) return null;
        var d = new DeletionRequest();
        d.id = e.id;
        d.createdAt = e.createdAt;
        d.tenantId = e.tenantId;
        d.updatedAt = e.updatedAt;
        d.rowVersion = e.rowVersion;
        d.createdBy = e.createdBy;
        d.updatedBy = e.updatedBy;
        d.requestKey = e.requestKey;
        d.resourceType = e.resourceType;
        d.resourceId = e.resourceId;
        d.requestedBy = e.requestedBy;
        d.reasonCode = e.reasonCode;
        d.status = e.status;
        d.scopeSnapshotJson = e.scopeSnapshotJson;
        d.externalLedgerKey = e.externalLedgerKey;
        d.externalLedgerConfirmedAt = e.externalLedgerConfirmedAt;
        d.deadlineAt = e.deadlineAt;
        d.completedAt = e.completedAt;
        d.traceId = e.traceId;
        return d;
    }

    private DeletionRequestEntity entity(DeletionRequest d) {
        var e = new DeletionRequestEntity();
        e.id = d.id;
        e.createdAt = d.createdAt;
        e.tenantId = d.tenantId;
        e.updatedAt = d.updatedAt;
        e.rowVersion = d.rowVersion;
        e.createdBy = d.createdBy;
        e.updatedBy = d.updatedBy;
        e.requestKey = d.requestKey;
        e.resourceType = d.resourceType;
        e.resourceId = d.resourceId;
        e.requestedBy = d.requestedBy;
        e.reasonCode = d.reasonCode;
        e.status = d.status;
        e.scopeSnapshotJson = d.scopeSnapshotJson;
        e.externalLedgerKey = d.externalLedgerKey;
        e.externalLedgerConfirmedAt = d.externalLedgerConfirmedAt;
        e.deadlineAt = d.deadlineAt;
        e.completedAt = d.completedAt;
        e.traceId = d.traceId;
        return e;
    }
}
