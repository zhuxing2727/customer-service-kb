package com.zhuxing.cskb.ingestion.domain.repository;

import com.zhuxing.cskb.ingestion.domain.model.DeletionRequest;
import java.time.Instant;
import java.util.List;

public interface DeletionRequestRepository {
    List<DeletionRequest> due(String tenantId, Instant now, int limit);

    DeletionRequest find(String tenantId, String id);

    DeletionRequest lock(String tenantId, String id);

    void insert(DeletionRequest row);

    void save(DeletionRequest row);
}
