package com.zhuxing.cskb.ingestion.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.ingestion.domain.model.EmbeddingMigration;
import com.zhuxing.cskb.ingestion.domain.repository.EmbeddingMigrationRepository;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.entity.EmbeddingMigrationEntity;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper.EmbeddingMigrationMapper;
import java.util.List;

public final class MybatisEmbeddingMigrationRepository implements EmbeddingMigrationRepository {
    private final EmbeddingMigrationMapper mapper;

    public MybatisEmbeddingMigrationRepository(EmbeddingMigrationMapper mapper) {
        this.mapper = mapper;
    }

    public EmbeddingMigration find(String tenantId, String id) {
        return domain(mapper.find(tenantId, id));
    }

    public EmbeddingMigration lock(String tenantId, String id) {
        return domain(mapper.lock(tenantId, id));
    }

    public void insert(EmbeddingMigration row) {
        if (mapper.insertRecord(entity(row)) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    public void save(EmbeddingMigration row) {
        if (mapper.updateRecord(entity(row)) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        row.rowVersion++;
    }

    public boolean hasOpen(String tenantId) {
        return mapper.hasOpen(tenantId) != 0;
    }

    public List<EmbeddingMigration> open(String tenantId) {
        return mapper.open(tenantId).stream().map(this::domain).toList();
    }

    private EmbeddingMigration domain(EmbeddingMigrationEntity e) {
        if (e == null) return null;
        var d = new EmbeddingMigration();
        d.id = e.id;
        d.createdAt = e.createdAt;
        d.tenantId = e.tenantId;
        d.updatedAt = e.updatedAt;
        d.rowVersion = e.rowVersion;
        d.createdBy = e.createdBy;
        d.updatedBy = e.updatedBy;
        d.sourceGeneration = e.sourceGeneration;
        d.targetGeneration = e.targetGeneration;
        d.sourceProfileId = e.sourceProfileId;
        d.targetProfileId = e.targetProfileId;
        d.status = e.status;
        d.configRevision = e.configRevision;
        d.coverageWatermark = e.coverageWatermark;
        d.totalManifests = e.totalManifests;
        d.readyManifests = e.readyManifests;
        d.evaluationReportRef = e.evaluationReportRef;
        d.rollbackUntil = e.rollbackUntil;
        d.failureCode = e.failureCode;
        return d;
    }

    private EmbeddingMigrationEntity entity(EmbeddingMigration d) {
        var e = new EmbeddingMigrationEntity();
        e.id = d.id;
        e.createdAt = d.createdAt;
        e.tenantId = d.tenantId;
        e.updatedAt = d.updatedAt;
        e.rowVersion = d.rowVersion;
        e.createdBy = d.createdBy;
        e.updatedBy = d.updatedBy;
        e.sourceGeneration = d.sourceGeneration;
        e.targetGeneration = d.targetGeneration;
        e.sourceProfileId = d.sourceProfileId;
        e.targetProfileId = d.targetProfileId;
        e.status = d.status;
        e.configRevision = d.configRevision;
        e.coverageWatermark = d.coverageWatermark;
        e.totalManifests = d.totalManifests;
        e.readyManifests = d.readyManifests;
        e.evaluationReportRef = d.evaluationReportRef;
        e.rollbackUntil = d.rollbackUntil;
        e.failureCode = d.failureCode;
        return e;
    }
}
