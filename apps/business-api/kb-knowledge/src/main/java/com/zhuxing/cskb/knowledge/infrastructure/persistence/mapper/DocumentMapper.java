package com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.entity.*;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface DocumentMapper extends BaseMapper<DocumentEntity> {
    TenantRow tenant(@Param("tenantId") String tenantId);

    TenantRow lockTenant(@Param("tenantId") String tenantId);

    Integer lockKnowledgeBase(@Param("tenantId") String tenantId, @Param("kbId") String kbId);

    int activeMember(@Param("tenantId") String tenantId, @Param("memberId") String memberId);

    DocumentEntity find(@Param("tenantId") String tenantId, @Param("documentId") String documentId);

    DocumentEntity lock(@Param("tenantId") String tenantId, @Param("documentId") String documentId);

    int insertDocument(
            @Param("tenantId") String tenantId,
            @Param("memberId") String memberId,
            @Param("entity") DocumentEntity entity);

    int advanceVersion(
            @Param("tenantId") String tenantId,
            @Param("documentId") String documentId,
            @Param("expectedVersion") long expectedVersion,
            @Param("memberId") String memberId);

    int change(
            @Param("tenantId") String tenantId,
            @Param("documentId") String documentId,
            @Param("expectedVersion") long expectedVersion,
            @Param("memberId") String memberId,
            @Param("title") String title,
            @Param("state") String state);

    int publish(
            @Param("tenantId") String tenantId,
            @Param("documentId") String documentId,
            @Param("expectedVersion") long expectedVersion,
            @Param("memberId") String memberId,
            @Param("versionId") String versionId);

    int bumpEpochs(@Param("tenantId") String tenantId);

    DocumentEntity upper(
            @Param("tenantId") String tenantId,
            @Param("kbId") String kbId,
            @Param("drafts") boolean drafts,
            @Param("status") String status,
            @Param("keyword") String keyword);

    List<DocumentEntity> list(
            @Param("tenantId") String tenantId,
            @Param("kbId") String kbId,
            @Param("drafts") boolean drafts,
            @Param("status") String status,
            @Param("keyword") String keyword,
            @Param("afterCreatedAt") Instant afterCreatedAt,
            @Param("afterId") String afterId,
            @Param("upperCreatedAt") Instant upperCreatedAt,
            @Param("upperId") String upperId,
            @Param("limit") int limit);

    record TenantRow(
            String generation,
            String targetGeneration,
            long authzEpoch,
            long contentEpoch,
            boolean frozen,
            String status) {}
}
