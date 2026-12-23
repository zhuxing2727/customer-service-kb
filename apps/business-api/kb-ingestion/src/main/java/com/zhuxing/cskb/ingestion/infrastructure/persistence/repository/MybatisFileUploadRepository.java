package com.zhuxing.cskb.ingestion.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.ingestion.domain.model.FileUpload;
import com.zhuxing.cskb.ingestion.domain.repository.FileUploadRepository;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.entity.FileUploadEntity;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper.FileUploadMapper;
import java.time.Instant;
import java.util.List;

public final class MybatisFileUploadRepository implements FileUploadRepository {
    private final FileUploadMapper mapper;

    public MybatisFileUploadRepository(FileUploadMapper mapper) {
        this.mapper = mapper;
    }

    public FileUpload find(String tenantId, String id) {
        return domain(mapper.find(tenantId, id));
    }

    public FileUpload lock(String tenantId, String id) {
        return domain(mapper.lock(tenantId, id));
    }

    public void insert(FileUpload row) {
        if (mapper.insertRecord(entity(row)) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    public void save(FileUpload row) {
        if (mapper.updateRecord(entity(row)) != 1)
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        row.rowVersion++;
    }

    public List<FileUpload> expired(String tenantId, Instant before, int limit) {
        return mapper.expired(tenantId, before, limit).stream().map(this::domain).toList();
    }

    public List<FileUpload> forScope(String tenantId, String kbId, List<String> fileIds) {
        return mapper.forScope(tenantId, kbId, fileIds).stream().map(this::domain).toList();
    }

    private FileUpload domain(FileUploadEntity e) {
        if (e == null) return null;
        var d = new FileUpload();
        d.id = e.id;
        d.createdAt = e.createdAt;
        d.tenantId = e.tenantId;
        d.updatedAt = e.updatedAt;
        d.rowVersion = e.rowVersion;
        d.createdBy = e.createdBy;
        d.updatedBy = e.updatedBy;
        d.kbId = e.kbId;
        d.uploadedBy = e.uploadedBy;
        d.bucket = e.bucket;
        d.objectKey = e.objectKey;
        d.objectVersion = e.objectVersion;
        d.originalName = e.originalName;
        d.declaredMime = e.declaredMime;
        d.detectedMime = e.detectedMime;
        d.expectedSize = e.expectedSize;
        d.actualSize = e.actualSize;
        d.sha256 = e.sha256;
        d.status = e.status;
        d.uploadExpiresAt = e.uploadExpiresAt;
        d.deletedAt = e.deletedAt;
        d.idempotencyKey = e.idempotencyKey;
        return d;
    }

    private FileUploadEntity entity(FileUpload d) {
        var e = new FileUploadEntity();
        e.id = d.id;
        e.createdAt = d.createdAt;
        e.tenantId = d.tenantId;
        e.updatedAt = d.updatedAt;
        e.rowVersion = d.rowVersion;
        e.createdBy = d.createdBy;
        e.updatedBy = d.updatedBy;
        e.kbId = d.kbId;
        e.uploadedBy = d.uploadedBy;
        e.bucket = d.bucket;
        e.objectKey = d.objectKey;
        e.objectVersion = d.objectVersion;
        e.originalName = d.originalName;
        e.declaredMime = d.declaredMime;
        e.detectedMime = d.detectedMime;
        e.expectedSize = d.expectedSize;
        e.actualSize = d.actualSize;
        e.sha256 = d.sha256;
        e.status = d.status;
        e.uploadExpiresAt = d.uploadExpiresAt;
        e.deletedAt = d.deletedAt;
        e.idempotencyKey = d.idempotencyKey;
        return e;
    }
}
