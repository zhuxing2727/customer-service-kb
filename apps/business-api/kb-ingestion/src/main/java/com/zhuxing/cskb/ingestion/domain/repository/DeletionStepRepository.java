package com.zhuxing.cskb.ingestion.domain.repository;

import com.zhuxing.cskb.ingestion.domain.model.DeletionStep;
import java.util.List;

public interface DeletionStepRepository {
    DeletionStep find(String tenantId, String id);

    DeletionStep lock(String tenantId, String id);

    void insert(DeletionStep row);

    void save(DeletionStep row);

    List<DeletionStep> byRequest(String tenantId, String requestId);
}
