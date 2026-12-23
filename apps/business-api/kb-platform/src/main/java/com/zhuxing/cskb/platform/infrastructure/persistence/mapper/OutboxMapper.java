package com.zhuxing.cskb.platform.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.platform.infrastructure.persistence.entity.OutboxEntity;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface OutboxMapper extends BaseMapper<OutboxEntity> {
    int append(
            @Param("id") String id,
            @Param("tenantId") String tenantId,
            @Param("eventId") String eventId,
            @Param("aggregateType") String aggregateType,
            @Param("aggregateId") String aggregateId,
            @Param("eventType") String eventType,
            @Param("payload") String payload,
            @Param("traceId") String traceId);

    List<OutboxEntity> due(@Param("tenantId") String tenantId, @Param("limit") int limit);

    int claim(
            @Param("tenantId") String tenantId,
            @Param("id") String id,
            @Param("owner") String owner);

    int sent(
            @Param("tenantId") String tenantId,
            @Param("id") String id,
            @Param("owner") String owner);

    int retry(
            @Param("tenantId") String tenantId,
            @Param("id") String id,
            @Param("owner") String owner,
            @Param("delay") int delay);
}
