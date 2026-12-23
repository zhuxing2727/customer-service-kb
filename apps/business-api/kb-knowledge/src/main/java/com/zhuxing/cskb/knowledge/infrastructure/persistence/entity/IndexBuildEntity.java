package com.zhuxing.cskb.knowledge.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("index_builds")
public class IndexBuildEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    @TableField("tenant_id")
    private String tenantId;

    @TableField("manifest_id")
    private String manifestId;

    @TableField("job_id")
    private String jobId;

    @TableField("generation")
    private String generation;

    @TableField("attempt")
    private int attempt;

    @TableField("fencing_token")
    private long fencingToken;

    @TableField("embedding_signature")
    private String embeddingSignature;

    @TableField("dimension")
    private int dimension;

    @TableField("physical_index_ref")
    private String physicalIndexRef;

    @TableField("status")
    private String status;

    @TableField("active_slot")
    private Integer activeSlot;

    @TableField("expected_chunks")
    private int expectedChunks;

    @TableField("indexed_chunks")
    private int indexedChunks;

    @TableField("checksum")
    private String checksum;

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

    public String getManifestId() {
        return manifestId;
    }

    public void setManifestId(String value) {
        this.manifestId = value;
    }

    public String getJobId() {
        return jobId;
    }

    public void setJobId(String value) {
        this.jobId = value;
    }

    public String getGeneration() {
        return generation;
    }

    public void setGeneration(String value) {
        this.generation = value;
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

    public String getEmbeddingSignature() {
        return embeddingSignature;
    }

    public void setEmbeddingSignature(String value) {
        this.embeddingSignature = value;
    }

    public int getDimension() {
        return dimension;
    }

    public void setDimension(int value) {
        this.dimension = value;
    }

    public String getPhysicalIndexRef() {
        return physicalIndexRef;
    }

    public void setPhysicalIndexRef(String value) {
        this.physicalIndexRef = value;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String value) {
        this.status = value;
    }

    public Integer getActiveSlot() {
        return activeSlot;
    }

    public void setActiveSlot(Integer value) {
        this.activeSlot = value;
    }

    public int getExpectedChunks() {
        return expectedChunks;
    }

    public void setExpectedChunks(int value) {
        this.expectedChunks = value;
    }

    public int getIndexedChunks() {
        return indexedChunks;
    }

    public void setIndexedChunks(int value) {
        this.indexedChunks = value;
    }

    public String getChecksum() {
        return checksum;
    }

    public void setChecksum(String value) {
        this.checksum = value;
    }
}
