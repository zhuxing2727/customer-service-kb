package com.zhuxing.cskb.governance.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("audit_events")
public class AuditEventEntity {
    @TableId(value = "id", type = IdType.INPUT)
    private String id;

    public String getId() {
        return id;
    }

    public void setId(String value) {
        this.id = value;
    }

    @TableField("actor_type")
    private String actorType;

    public String getActorType() {
        return actorType;
    }

    public void setActorType(String value) {
        this.actorType = value;
    }

    @TableField("actor_member_id")
    private String actorMemberId;

    public String getActorMemberId() {
        return actorMemberId;
    }

    public void setActorMemberId(String value) {
        this.actorMemberId = value;
    }

    @TableField("action")
    private String action;

    public String getAction() {
        return action;
    }

    public void setAction(String value) {
        this.action = value;
    }

    @TableField("resource_type")
    private String resourceType;

    public String getResourceType() {
        return resourceType;
    }

    public void setResourceType(String value) {
        this.resourceType = value;
    }

    @TableField("resource_id")
    private String resourceId;

    public String getResourceId() {
        return resourceId;
    }

    public void setResourceId(String value) {
        this.resourceId = value;
    }

    @TableField("outcome")
    private String outcome;

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String value) {
        this.outcome = value;
    }

    @TableField("occurred_at")
    private java.time.Instant occurredAt;

    public java.time.Instant getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(java.time.Instant value) {
        this.occurredAt = value;
    }

    @TableField("trace_id")
    private String traceId;

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String value) {
        this.traceId = value;
    }
}
