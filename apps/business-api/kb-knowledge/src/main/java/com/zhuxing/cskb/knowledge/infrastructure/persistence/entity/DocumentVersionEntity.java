package com.zhuxing.cskb.knowledge.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.Instant;

@TableName("document_versions")
public class DocumentVersionEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    @TableField("tenant_id")
    private String tenantId;

    @TableField("document_id")
    private String documentId;

    @TableField("file_object_id")
    private String fileObjectId;

    @TableField("version_no")
    private int versionNo;

    @TableField("processing_status")
    private String processingStatus;

    @TableField("active_manifest_id")
    private String activeManifestId;

    @TableField("current_job_id")
    private String currentJobId;

    @TableField("parser_profile")
    private String parserProfile;

    @TableField("chunk_profile")
    private String chunkProfile;

    @TableField("source_sha256")
    private String sourceSha256;

    @TableField("page_count")
    private Integer pageCount;

    @TableField("chunk_count")
    private Integer chunkCount;

    @TableField("failure_code")
    private String failureCode;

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

    public String getDocumentId() {
        return documentId;
    }

    public void setDocumentId(String value) {
        this.documentId = value;
    }

    public String getFileObjectId() {
        return fileObjectId;
    }

    public void setFileObjectId(String value) {
        this.fileObjectId = value;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(int value) {
        this.versionNo = value;
    }

    public String getProcessingStatus() {
        return processingStatus;
    }

    public void setProcessingStatus(String value) {
        this.processingStatus = value;
    }

    public String getActiveManifestId() {
        return activeManifestId;
    }

    public void setActiveManifestId(String value) {
        this.activeManifestId = value;
    }

    public String getCurrentJobId() {
        return currentJobId;
    }

    public void setCurrentJobId(String value) {
        this.currentJobId = value;
    }

    public String getParserProfile() {
        return parserProfile;
    }

    public void setParserProfile(String value) {
        this.parserProfile = value;
    }

    public String getChunkProfile() {
        return chunkProfile;
    }

    public void setChunkProfile(String value) {
        this.chunkProfile = value;
    }

    public String getSourceSha256() {
        return sourceSha256;
    }

    public void setSourceSha256(String value) {
        this.sourceSha256 = value;
    }

    public Integer getPageCount() {
        return pageCount;
    }

    public void setPageCount(Integer value) {
        this.pageCount = value;
    }

    public Integer getChunkCount() {
        return chunkCount;
    }

    public void setChunkCount(Integer value) {
        this.chunkCount = value;
    }

    public String getFailureCode() {
        return failureCode;
    }

    public void setFailureCode(String value) {
        this.failureCode = value;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant value) {
        this.createdAt = value;
    }
}
