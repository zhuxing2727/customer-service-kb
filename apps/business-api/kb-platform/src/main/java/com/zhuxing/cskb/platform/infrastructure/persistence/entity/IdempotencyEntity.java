package com.zhuxing.cskb.platform.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("api_idempotency_records")
public record IdempotencyEntity(
        @TableId String id,
        String tenantId,
        String actorMemberId,
        String operation,
        String idempotencyKey,
        String requestHash,
        String status,
        String resourceType,
        String resourceId,
        Integer httpStatus,
        String responseSummaryJson) {}
