package com.zhuxing.cskb.platform.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("outbox_events")
public record OutboxEntity(
        @TableId String id,
        String eventId,
        String eventType,
        String payloadJson,
        int attemptCount) {}
