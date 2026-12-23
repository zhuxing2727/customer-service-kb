package com.zhuxing.cskb.platform.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.platform.infrastructure.persistence.entity.InboxEntity;
import org.apache.ibatis.annotations.Param;

public interface InboxMapper extends BaseMapper<InboxEntity> {
    InboxEntity find(
            @Param("tenantId") String tenantId,
            @Param("consumer") String consumer,
            @Param("eventId") String eventId);

    int begin(
            @Param("id") String id,
            @Param("tenantId") String tenantId,
            @Param("consumer") String consumer,
            @Param("eventId") String eventId,
            @Param("eventType") String eventType,
            @Param("hash") String hash);

    int complete(
            @Param("tenantId") String tenantId,
            @Param("consumer") String consumer,
            @Param("eventId") String eventId);
}
