package com.zhuxing.cskb.knowledge.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.Instant;

@TableName("document_chunks")
public class DocumentChunkEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    @TableField("tenant_id")
    private String tenantId;

    @TableField("kb_id")
    private String kbId;

    @TableField("document_id")
    private String documentId;

    @TableField("version_id")
    private String versionId;

    @TableField("manifest_id")
    private String manifestId;

    @TableField("chunk_ordinal")
    private int chunkOrdinal;

    @TableField("content")
    private String content;

    @TableField("content_sha256")
    private String contentSha256;

    @TableField("token_count")
    private int tokenCount;

    @TableField("char_start")
    private int charStart;

    @TableField("char_end")
    private int charEnd;

    @TableField("page_start")
    private Integer pageStart;

    @TableField("page_end")
    private Integer pageEnd;

    @TableField("heading_path")
    private String headingPath;

    @TableField("block_type")
    private String blockType;

    @TableField("anchor_json")
    private String anchorJson;

    @TableField("source_quality")
    private String sourceQuality;

    @TableField("created_at")
    private Instant createdAt;

    @TableField(exist = false)
    private String documentTitle;

    @TableField(exist = false)
    private String indexBuildId;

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

    public String getDocumentId() {
        return documentId;
    }

    public void setDocumentId(String value) {
        this.documentId = value;
    }

    public String getVersionId() {
        return versionId;
    }

    public void setVersionId(String value) {
        this.versionId = value;
    }

    public String getManifestId() {
        return manifestId;
    }

    public void setManifestId(String value) {
        this.manifestId = value;
    }

    public int getChunkOrdinal() {
        return chunkOrdinal;
    }

    public void setChunkOrdinal(int value) {
        this.chunkOrdinal = value;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String value) {
        this.content = value;
    }

    public String getContentSha256() {
        return contentSha256;
    }

    public void setContentSha256(String value) {
        this.contentSha256 = value;
    }

    public int getTokenCount() {
        return tokenCount;
    }

    public void setTokenCount(int value) {
        this.tokenCount = value;
    }

    public int getCharStart() {
        return charStart;
    }

    public void setCharStart(int value) {
        this.charStart = value;
    }

    public int getCharEnd() {
        return charEnd;
    }

    public void setCharEnd(int value) {
        this.charEnd = value;
    }

    public Integer getPageStart() {
        return pageStart;
    }

    public void setPageStart(Integer value) {
        this.pageStart = value;
    }

    public Integer getPageEnd() {
        return pageEnd;
    }

    public void setPageEnd(Integer value) {
        this.pageEnd = value;
    }

    public String getHeadingPath() {
        return headingPath;
    }

    public void setHeadingPath(String value) {
        this.headingPath = value;
    }

    public String getBlockType() {
        return blockType;
    }

    public void setBlockType(String value) {
        this.blockType = value;
    }

    public String getAnchorJson() {
        return anchorJson;
    }

    public void setAnchorJson(String value) {
        this.anchorJson = value;
    }

    public String getSourceQuality() {
        return sourceQuality;
    }

    public void setSourceQuality(String value) {
        this.sourceQuality = value;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant value) {
        this.createdAt = value;
    }

    public String getDocumentTitle() {
        return documentTitle;
    }

    public void setDocumentTitle(String value) {
        this.documentTitle = value;
    }

    public String getIndexBuildId() {
        return indexBuildId;
    }

    public void setIndexBuildId(String value) {
        this.indexBuildId = value;
    }
}
