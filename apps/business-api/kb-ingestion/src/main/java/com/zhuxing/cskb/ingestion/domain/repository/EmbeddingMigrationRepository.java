package com.zhuxing.cskb.ingestion.domain.repository;

import com.zhuxing.cskb.ingestion.domain.model.EmbeddingMigration;
import java.util.List;

public interface EmbeddingMigrationRepository {
    EmbeddingMigration find(String tenantId, String id);

    EmbeddingMigration lock(String tenantId, String id);

    void insert(EmbeddingMigration row);

    void save(EmbeddingMigration row);

    /** Nonlocking hint only; actual work must lock tenant before rechecking open rows. */
    boolean hasOpen(String tenantId);

    List<EmbeddingMigration> open(String tenantId);
}
