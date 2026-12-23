package com.zhuxing.cskb.platform.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.platform.infrastructure.persistence.entity.IdempotencyEntity;
import org.apache.ibatis.annotations.Param;

public interface IdempotencyMapper extends BaseMapper<IdempotencyEntity> {
    IdempotencyEntity find(
            @Param("tenantId") String tenantId,
            @Param("actorId") String actorId,
            @Param("operation") String operation,
            @Param("key") String key);

    int begin(
            @Param("id") String id,
            @Param("tenantId") String tenantId,
            @Param("actorId") String actorId,
            @Param("operation") String operation,
            @Param("key") String key,
            @Param("hash") String hash);

    int complete(
            @Param("id") String id,
            @Param("tenantId") String tenantId,
            @Param("type") String type,
            @Param("resourceId") String resourceId,
            @Param("status") int status,
            @Param("summary") String summary);
}
