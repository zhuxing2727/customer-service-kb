package com.zhuxing.cskb.knowledge.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.Instant;

@TableName("documents")
public class DocumentEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    @TableField("tenant_id")
    private String tenantId;

    @TableField("kb_id")
    private String kbId;

    @TableField("title")
    private String title;

    @TableField("state")
    private String state;

    @TableField("published_version_id")
    private String publishedVersionId;

    @TableField("row_version")
    private long rowVersion;

    @TableField("next_version_no")
    private int nextVersionNo;

    @TableField("created_at")
    private Instant createdAt;

    public String getId() {
        return id;
    }

    public void setId(String value) {
        this.id = value;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String value) {
        this.tenantId = value;
    }

    public String getKbId() {
        return kbId;
    }

    public void setKbId(String value) {
        this.kbId = value;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String value) {
        this.title = value;
    }

    public String getState() {
        return state;
    }

    public void setState(String value) {
        this.state = value;
    }

    public String getPublishedVersionId() {
        return publishedVersionId;
    }

    public void setPublishedVersionId(String value) {
        this.publishedVersionId = value;
    }

    public long getRowVersion() {
        return rowVersion;
    }

    public void setRowVersion(long value) {
        this.rowVersion = value;
    }

    public int getNextVersionNo() {
        return nextVersionNo;
    }

    public void setNextVersionNo(int value) {
        this.nextVersionNo = value;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant value) {
        this.createdAt = value;
    }
}
