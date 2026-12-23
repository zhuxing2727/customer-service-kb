package com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.entity.EmbeddingMigrationEntity;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface EmbeddingMigrationMapper extends BaseMapper<EmbeddingMigrationEntity> {
    EmbeddingMigrationEntity find(@Param("tenantId") String tenantId, @Param("id") String id);

    EmbeddingMigrationEntity lock(@Param("tenantId") String tenantId, @Param("id") String id);

    int insertRecord(@Param("row") EmbeddingMigrationEntity row);

    int updateRecord(@Param("row") EmbeddingMigrationEntity row);

    int hasOpen(@Param("tenantId") String tenantId);

    List<EmbeddingMigrationEntity> open(@Param("tenantId") String tenantId);
}
