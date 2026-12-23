package com.zhuxing.cskb.ingestion.domain.repository;

import com.zhuxing.cskb.ingestion.domain.model.IngestJob;
import java.time.Instant;
import java.util.List;

public interface IngestJobRepository {
    IngestJob succeededIngest(String tenantId, String versionId, String manifestId);

    boolean rebuildPending(String tenantId, String manifestId, String generation);

    List<IngestJob> validationDue(String tenantId, Instant now, int limit);

    IngestJob find(String tenantId, String id);

    IngestJob lock(String tenantId, String id);

    void insert(IngestJob row);

    void save(IngestJob row);

    List<IngestJob> recoverable(String tenantId, Instant now, int limit);

    void cancelDocuments(String tenantId, List<String> documentIds);

    boolean acceptCompletionFence(
            String tenantId, String id, int attempt, long fence, String worker, Instant now);
}
