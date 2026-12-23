package com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.entity.DeletionStepEntity;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface DeletionStepMapper extends BaseMapper<DeletionStepEntity> {
    DeletionStepEntity find(@Param("tenantId") String tenantId, @Param("id") String id);

    DeletionStepEntity lock(@Param("tenantId") String tenantId, @Param("id") String id);

    int insertRecord(@Param("row") DeletionStepEntity row);

    int updateRecord(@Param("row") DeletionStepEntity row);

    List<DeletionStepEntity> byRequest(
            @Param("tenantId") String tenantId, @Param("requestId") String requestId);
}
