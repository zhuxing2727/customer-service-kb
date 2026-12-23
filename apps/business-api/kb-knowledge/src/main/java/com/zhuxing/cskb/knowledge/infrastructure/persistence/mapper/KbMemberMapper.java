package com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.entity.KbMemberEntity;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface KbMemberMapper extends BaseMapper<KbMemberEntity> {
    int lockActiveTenant(@Param("tenantId") String tenantId);

    int lockActiveKnowledgeBase(@Param("tenantId") String tenantId, @Param("kbId") String kbId);

    int lockActiveMember(@Param("tenantId") String tenantId, @Param("memberId") String memberId);

    KbMemberEntity findForUpdate(
            @Param("tenantId") String tenantId,
            @Param("kbId") String kbId,
            @Param("memberId") String memberId);

    int countActiveOwners(@Param("tenantId") String tenantId, @Param("kbId") String kbId);

    int insertMembership(
            @Param("id") String id,
            @Param("kbId") String kbId,
            @Param("memberId") String memberId,
            @Param("role") String role,
            @Param("actorMemberId") String actorMemberId);

    int changeRole(
            @Param("tenantId") String tenantId,
            @Param("kbId") String kbId,
            @Param("memberId") String memberId,
            @Param("role") String role,
            @Param("actorMemberId") String actorMemberId,
            @Param("expectedVersion") long expectedVersion);

    int deleteMembership(
            @Param("tenantId") String tenantId,
            @Param("kbId") String kbId,
            @Param("memberId") String memberId);

    int incrementKnowledgeBaseAcl(
            @Param("tenantId") String tenantId,
            @Param("kbId") String kbId,
            @Param("actorMemberId") String actorMemberId);

    int incrementTenantEpoch(@Param("tenantId") String tenantId);

    int insertKnowledgeBase(
            @Param("kbId") String kbId,
            @Param("actorMemberId") String actorMemberId,
            @Param("name") String name,
            @Param("description") String description);

    int updateKnowledgeBase(
            @Param("tenantId") String tenantId,
            @Param("kbId") String kbId,
            @Param("actorMemberId") String actorMemberId,
            @Param("name") String name,
            @Param("description") String description,
            @Param("descriptionProvided") boolean descriptionProvided,
            @Param("expectedVersion") long expectedVersion);

    KnowledgeBaseRow findActiveKnowledgeBase(
            @Param("tenantId") String tenantId, @Param("kbId") String kbId);

    CursorRow findKnowledgeBaseListUpperBound(
            @Param("tenantId") String tenantId,
            @Param("memberId") String memberId,
            @Param("keyword") String keyword);

    List<KnowledgeBaseRow> listKnowledgeBases(
            @Param("tenantId") String tenantId,
            @Param("memberId") String memberId,
            @Param("keyword") String keyword,
            @Param("afterCreatedAt") Instant afterCreatedAt,
            @Param("afterId") String afterId,
            @Param("upperCreatedAt") Instant upperCreatedAt,
            @Param("upperId") String upperId,
            @Param("limit") int limit);

    CursorRow findMemberListUpperBound(
            @Param("tenantId") String tenantId, @Param("kbId") String kbId);

    List<MemberRow> listMembers(
            @Param("tenantId") String tenantId,
            @Param("kbId") String kbId,
            @Param("afterCreatedAt") Instant afterCreatedAt,
            @Param("afterId") String afterId,
            @Param("upperCreatedAt") Instant upperCreatedAt,
            @Param("upperId") String upperId,
            @Param("limit") int limit);

    MemberRow findActiveMember(
            @Param("tenantId") String tenantId,
            @Param("kbId") String kbId,
            @Param("memberId") String memberId);

    String findActiveRoleForAuthorization(
            @Param("tenantId") String tenantId,
            @Param("memberId") String memberId,
            @Param("kbId") String kbId);

    record KnowledgeBaseRow(
            String kbId,
            String name,
            String description,
            String status,
            long rowVersion,
            Instant createdAt,
            String kbRole) {}

    record CursorRow(String itemId, Instant createdAt) {}

    record MemberRow(
            String memberId,
            String kbId,
            String displayName,
            String kbRole,
            Instant createdAt,
            String id) {}
}
