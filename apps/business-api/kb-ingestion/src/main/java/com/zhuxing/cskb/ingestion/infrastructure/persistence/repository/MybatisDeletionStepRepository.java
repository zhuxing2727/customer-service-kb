package com.zhuxing.cskb.ingestion.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.ingestion.domain.model.DeletionStep;
import com.zhuxing.cskb.ingestion.domain.repository.DeletionStepRepository;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.entity.DeletionStepEntity;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper.DeletionStepMapper;
import java.util.List;

public final class MybatisDeletionStepRepository implements DeletionStepRepository {
    private final DeletionStepMapper mapper;

    public MybatisDeletionStepRepository(DeletionStepMapper mapper) {
        this.mapper = mapper;
    }

    public DeletionStep find(String tenantId, String id) {
        return domain(mapper.find(tenantId, id));
    }

    public DeletionStep lock(String tenantId, String id) {
        return domain(mapper.lock(tenantId, id));
    }

    public void insert(DeletionStep row) {
        if (mapper.insertRecord(entity(row)) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    public void save(DeletionStep row) {
        if (mapper.updateRecord(entity(row)) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        row.rowVersion++;
    }

    public List<DeletionStep> byRequest(String tenantId, String requestId) {
        return mapper.byRequest(tenantId, requestId).stream().map(this::domain).toList();
    }

    private DeletionStep domain(DeletionStepEntity e) {
        if (e == null) return null;
        var d = new DeletionStep();
        d.id = e.id;
        d.createdAt = e.createdAt;
        d.tenantId = e.tenantId;
        d.updatedAt = e.updatedAt;
        d.rowVersion = e.rowVersion;
        d.requestId = e.requestId;
        d.stepKey = e.stepKey;
        d.targetRef = e.targetRef;
        d.status = e.status;
        d.attempt = e.attempt;
        d.fencingToken = e.fencingToken;
        d.leaseOwner = e.leaseOwner;
        d.leaseExpiresAt = e.leaseExpiresAt;
        d.nextRetryAt = e.nextRetryAt;
        d.completedAt = e.completedAt;
        d.resultHash = e.resultHash;
        d.safeErrorCode = e.safeErrorCode;
        return d;
    }

    private DeletionStepEntity entity(DeletionStep d) {
        var e = new DeletionStepEntity();
        e.id = d.id;
        e.createdAt = d.createdAt;
        e.tenantId = d.tenantId;
        e.updatedAt = d.updatedAt;
        e.rowVersion = d.rowVersion;
        e.requestId = d.requestId;
        e.stepKey = d.stepKey;
        e.targetRef = d.targetRef;
        e.status = d.status;
        e.attempt = d.attempt;
        e.fencingToken = d.fencingToken;
        e.leaseOwner = d.leaseOwner;
        e.leaseExpiresAt = d.leaseExpiresAt;
        e.nextRetryAt = d.nextRetryAt;
        e.completedAt = d.completedAt;
        e.resultHash = d.resultHash;
        e.safeErrorCode = d.safeErrorCode;
        return e;
    }
}
