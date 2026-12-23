package com.zhuxing.cskb.governance.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("concurrency_leases")
public class ConcurrencyLeaseEntity {
    @TableId(value = "id", type = IdType.INPUT)
    public String id;

    @TableField("tenant_id")
    public String tenantId;

    @TableField("turn_id")
    public String turnId;

    @TableField("job_id")
    public String jobId;

    @TableField("scope_key")
    public String scopeKey;

    @TableField("slot_no")
    public int slotNo;

    @TableField("owner_instance")
    public String ownerInstance;

    @TableField("lease_token")
    public String leaseToken;

    @TableField("expires_at")
    public java.time.Instant expiresAt;

    @TableField("heartbeat_at")
    public java.time.Instant heartbeatAt;
}
