package com.zhuxing.cskb.governance.domain.model;

public record LeaseSlot(
        String id,
        String tenantId,
        String turnId,
        String jobId,
        String scopeKey,
        int slotNo,
        String ownerInstance,
        String leaseToken,
        java.time.Instant expiresAt,
        java.time.Instant heartbeatAt) {}
