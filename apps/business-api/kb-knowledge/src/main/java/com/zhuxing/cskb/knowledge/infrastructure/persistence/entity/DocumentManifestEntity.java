package com.zhuxing.cskb.knowledge.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("document_manifests")
public class DocumentManifestEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    @TableField("tenant_id")
    private String tenantId;

    @TableField("version_id")
    private String versionId;

    @TableField("job_id")
    private String jobId;

    @TableField("attempt")
    private int attempt;

    @TableField("fencing_token")
    private long fencingToken;

    @TableField("status")
    private String status;

    @TableField("manifest_object_key")
    private String manifestObjectKey;

    @TableField("manifest_sha256")
    private String manifestSha256;

    @TableField("content_signature")
    private String contentSignature;

    @TableField("parser_signature")
    private String parserSignature;

    @TableField("chunk_signature")
    private String chunkSignature;

    @TableField("chunk_count")
    private int chunkCount;

    @TableField("imported_chunk_count")
    private int importedChunkCount;

    @TableField("index_targets_json")
    private String indexTargetsJson;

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

    public String getVersionId() {
        return versionId;
    }

    public void setVersionId(String value) {
        this.versionId = value;
    }

    public String getJobId() {
        return jobId;
    }

    public void setJobId(String value) {
        this.jobId = value;
    }

    public int getAttempt() {
        return attempt;
    }

    public void setAttempt(int value) {
        this.attempt = value;
    }

    public long getFencingToken() {
        return fencingToken;
    }

    public void setFencingToken(long value) {
        this.fencingToken = value;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String value) {
        this.status = value;
    }

    public String getManifestObjectKey() {
        return manifestObjectKey;
    }

    public void setManifestObjectKey(String value) {
        this.manifestObjectKey = value;
    }

    public String getManifestSha256() {
        return manifestSha256;
    }

    public void setManifestSha256(String value) {
        this.manifestSha256 = value;
    }

    public String getContentSignature() {
        return contentSignature;
    }

    public void setContentSignature(String value) {
        this.contentSignature = value;
    }

    public String getParserSignature() {
        return parserSignature;
    }

    public void setParserSignature(String value) {
        this.parserSignature = value;
    }

    public String getChunkSignature() {
        return chunkSignature;
    }

    public void setChunkSignature(String value) {
        this.chunkSignature = value;
    }

    public int getChunkCount() {
        return chunkCount;
    }

    public void setChunkCount(int value) {
        this.chunkCount = value;
    }

    public int getImportedChunkCount() {
        return importedChunkCount;
    }

    public void setImportedChunkCount(int value) {
        this.importedChunkCount = value;
    }

    public String getIndexTargetsJson() {
        return indexTargetsJson;
    }

    public void setIndexTargetsJson(String value) {
        this.indexTargetsJson = value;
    }
}
