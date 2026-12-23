package com.zhuxing.cskb.ingestion.domain.repository;

import com.zhuxing.cskb.ingestion.domain.model.FileUpload;
import java.time.Instant;
import java.util.List;

public interface FileUploadRepository {
    List<FileUpload> forScope(String tenantId, String kbId, List<String> fileIds);

    FileUpload find(String tenantId, String id);

    FileUpload lock(String tenantId, String id);

    void insert(FileUpload row);

    void save(FileUpload row);

    List<FileUpload> expired(String tenantId, Instant before, int limit);
}
