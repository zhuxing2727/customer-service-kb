package com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.entity.DeletionRequestEntity;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface DeletionRequestMapper extends BaseMapper<DeletionRequestEntity> {
    List<DeletionRequestEntity> due(
            @Param("tenantId") String tenantId,
            @Param("now") Instant now,
            @Param("limit") int limit);

    DeletionRequestEntity find(@Param("tenantId") String tenantId, @Param("id") String id);

    DeletionRequestEntity lock(@Param("tenantId") String tenantId, @Param("id") String id);

    int insertRecord(@Param("row") DeletionRequestEntity row);

    int updateRecord(@Param("row") DeletionRequestEntity row);
}
