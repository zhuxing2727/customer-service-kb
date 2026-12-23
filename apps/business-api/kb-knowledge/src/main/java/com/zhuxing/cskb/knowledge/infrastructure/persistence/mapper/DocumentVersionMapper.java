package com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.entity.*;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface DocumentVersionMapper extends BaseMapper<DocumentVersionEntity> {
    DocumentVersionEntity find(
            @Param("tenantId") String tenantId,
            @Param("documentId") String documentId,
            @Param("versionId") String versionId);

    DocumentVersionEntity lock(
            @Param("tenantId") String tenantId,
            @Param("documentId") String documentId,
            @Param("versionId") String versionId);

    DocumentVersionEntity forFile(
            @Param("tenantId") String tenantId,
            @Param("kbId") String kbId,
            @Param("fileObjectId") String fileObjectId);

    int insertVersion(
            @Param("tenantId") String tenantId,
            @Param("memberId") String memberId,
            @Param("entity") DocumentVersionEntity entity);

    int attachJob(
            @Param("tenantId") String tenantId,
            @Param("documentId") String documentId,
            @Param("versionId") String versionId,
            @Param("jobId") String jobId);

    DocumentVersionEntity upper(
            @Param("tenantId") String tenantId,
            @Param("documentId") String documentId,
            @Param("visibleVersionId") String visibleVersionId);

    List<DocumentVersionEntity> list(
            @Param("tenantId") String tenantId,
            @Param("documentId") String documentId,
            @Param("visibleVersionId") String visibleVersionId,
            @Param("afterCreatedAt") Instant afterCreatedAt,
            @Param("afterId") String afterId,
            @Param("upperCreatedAt") Instant upperCreatedAt,
            @Param("upperId") String upperId,
            @Param("limit") int limit);

    int activateManifest(
            @Param("tenantId") String tenantId,
            @Param("documentId") String documentId,
            @Param("versionId") String versionId,
            @Param("manifestId") String manifestId,
            @Param("chunkCount") int chunkCount,
            @Param("pageCount") Integer pageCount,
            @Param("characters") long characters);
}
