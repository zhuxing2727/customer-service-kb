package com.zhuxing.cskb.identity.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.identity.infrastructure.persistence.entity.TenantMemberEntity;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface TenantMemberMapper extends BaseMapper<TenantMemberEntity> {
    String findMembership(@Param("tenantId") String tenantId, @Param("userId") String userId);

    List<String> permissions(
            @Param("tenantId") String tenantId, @Param("memberId") String memberId);

    TenantRow currentTenant(@Param("tenantId") String tenantId, @Param("memberId") String memberId);

    List<OwnTenantRow> findOwnTenants(@Param("userId") String userId);

    CursorRow findMemberListUpperBound(
            @Param("tenantId") String tenantId,
            @Param("status") String status,
            @Param("keyword") String keyword,
            @Param("normalizedKeyword") String normalizedKeyword);

    List<MemberRow> listMemberRows(
            @Param("tenantId") String tenantId,
            @Param("status") String status,
            @Param("keyword") String keyword,
            @Param("normalizedKeyword") String normalizedKeyword,
            @Param("afterCreatedAt") Instant afterCreatedAt,
            @Param("afterId") String afterId,
            @Param("upperCreatedAt") Instant upperCreatedAt,
            @Param("upperId") String upperId,
            @Param("limit") int limit);

    MemberRow findMember(
            @Param("tenantId") String tenantId,
            @Param("memberId") String memberId,
            @Param("lock") boolean lock);

    MemberRow findMemberForUser(@Param("tenantId") String tenantId, @Param("userId") String userId);

    List<String> roleIds(@Param("tenantId") String tenantId, @Param("memberId") String memberId);

    List<RoleRow> roles(@Param("tenantId") String tenantId);

    List<String> rolePermissions(
            @Param("tenantId") String tenantId, @Param("roleId") String roleId);

    Integer lockActiveTenant(@Param("tenantId") String tenantId);

    Integer isManager(@Param("tenantId") String tenantId, @Param("memberId") String memberId);

    Integer isAdmin(@Param("tenantId") String tenantId, @Param("memberId") String memberId);

    int countActiveAdmins(@Param("tenantId") String tenantId);

    int countActiveRoles(
            @Param("tenantId") String tenantId, @Param("roleIds") List<String> roleIds);

    int countAdminRoles(@Param("tenantId") String tenantId, @Param("roleIds") List<String> roleIds);

    int insertInvitation(
            @Param("id") String id,
            @Param("userId") String userId,
            @Param("tokenHash") String tokenHash);

    int renewInvitation(
            @Param("tenantId") String tenantId,
            @Param("memberId") String memberId,
            @Param("tokenHash") String tokenHash);

    int deleteRoles(@Param("tenantId") String tenantId, @Param("memberId") String memberId);

    int insertRole(
            @Param("id") String id,
            @Param("memberId") String memberId,
            @Param("roleId") String roleId);

    int disableMember(
            @Param("tenantId") String tenantId,
            @Param("memberId") String memberId,
            @Param("version") long version);

    int incrementMemberVersion(
            @Param("tenantId") String tenantId,
            @Param("memberId") String memberId,
            @Param("version") long version);

    int incrementTenantEpoch(@Param("tenantId") String tenantId);

    InvitationRow findInvitationByTokenHash(@Param("tokenHash") String tokenHash);

    InvitationRow lockInvitation(
            @Param("tenantId") String tenantId, @Param("tokenHash") String tokenHash);

    int activateInvitation(@Param("tenantId") String tenantId, @Param("memberId") String memberId);

    record MemberRow(
            String memberId,
            String userId,
            String loginName,
            String displayName,
            String status,
            long version,
            Instant createdAt) {}

    record TenantRow(String id, String name, String status, String timezone, String policy) {}

    record OwnTenantRow(String tenantId, String name, String memberId) {}

    record RoleRow(String id, String code, String name) {}

    record CursorRow(String id, Instant createdAt) {}

    record InvitationRow(String tenantId, String memberId, String userId, Instant expiresAt) {}
}
