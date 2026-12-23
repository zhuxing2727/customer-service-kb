package com.zhuxing.cskb.governance.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.Instant;

@TableName("audit_events")
public class GovernanceAuditReadEntity {
    @TableId(value = "id", type = IdType.INPUT)
    public String id;

    public Instant createdAt;
    public String actorType;
    public String actorMemberId;
    public String action;
    public String resourceType;
    public String resourceId;
    public String outcome;
    public Instant occurredAt;
}
