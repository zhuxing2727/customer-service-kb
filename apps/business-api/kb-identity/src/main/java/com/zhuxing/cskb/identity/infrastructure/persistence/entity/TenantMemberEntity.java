package com.zhuxing.cskb.identity.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("tenant_members")
public class TenantMemberEntity {
    @TableId(value = "id", type = IdType.INPUT)
    private String id;

    public String getId() {
        return id;
    }

    public void setId(String value) {
        this.id = value;
    }

    @TableField("tenant_id")
    private String tenantId;

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String value) {
        this.tenantId = value;
    }

    @TableField("user_id")
    private String userId;

    public String getUserId() {
        return userId;
    }

    public void setUserId(String value) {
        this.userId = value;
    }

    @TableField("status")
    private String status;

    public String getStatus() {
        return status;
    }

    public void setStatus(String value) {
        this.status = value;
    }

    @TableField("row_version")
    private Long rowVersion;

    public Long getRowVersion() {
        return rowVersion;
    }

    public void setRowVersion(Long value) {
        this.rowVersion = value;
    }

    @TableField("created_at")
    private java.time.Instant createdAt;

    public java.time.Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(java.time.Instant value) {
        this.createdAt = value;
    }
}
