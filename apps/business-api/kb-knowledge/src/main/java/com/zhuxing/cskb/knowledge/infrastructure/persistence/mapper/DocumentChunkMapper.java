package com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.entity.*;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface DocumentChunkMapper extends BaseMapper<DocumentChunkEntity> {
    int insertBatch(
            @Param("tenantId") String tenantId,
            @Param("entities") List<DocumentChunkEntity> entities);

    int count(@Param("tenantId") String tenantId, @Param("manifestId") String manifestId);

    int degraded(@Param("tenantId") String tenantId, @Param("manifestId") String manifestId);

    DocumentChunkEntity upper(
            @Param("tenantId") String tenantId, @Param("manifestId") String manifestId);

    List<DocumentChunkEntity> list(
            @Param("tenantId") String tenantId,
            @Param("manifestId") String manifestId,
            @Param("afterCreatedAt") Instant afterCreatedAt,
            @Param("afterId") String afterId,
            @Param("upperCreatedAt") Instant upperCreatedAt,
            @Param("upperId") String upperId,
            @Param("limit") int limit);
}
