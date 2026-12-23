package com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.entity.*;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface KnowledgeDeletionMapper extends BaseMapper<DocumentEntity> {
    ControlRow control(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId,
            @Param("lock") boolean lock);

    Integer lockKnowledgeBaseAny(@Param("tenantId") String tenantId, @Param("kbId") String kbId);

    List<String> documentIds(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    List<DocumentVersionEntity> versions(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    List<DocumentManifestEntity> manifests(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    List<BuildRow> builds(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int blockDocuments(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId,
            @Param("requestId") String requestId);

    int blockKnowledgeBase(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int blockVersions(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int blockManifests(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int blockBuilds(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int maskChunks(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int maskVersions(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int maskDocuments(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int maskKnowledgeBase(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int residual(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int tombstoneDocuments(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int tombstoneKnowledgeBase(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int tombstoneVersions(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int tombstoneManifests(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    int tombstoneBuilds(
            @Param("tenantId") String tenantId,
            @Param("scope") String scope,
            @Param("resourceId") String resourceId);

    record ControlRow(String kbId, String state, long rowVersion, String deletionRequestId) {}

    record BuildRow(
            String manifestId, String indexBuildId, String generation, String physicalIndexRef) {}
}
