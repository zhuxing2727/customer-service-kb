package com.zhuxing.cskb.identity.api;

import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

/**
 * Tenant-scoped capabilities. Callers pass authenticated user and an explicitly selected tenant.
 */
public interface TenantAdministration {
    record CurrentTenant(
            ResourceId tenantId,
            String name,
            String status,
            String timezone,
            int schemaVersion,
            int chatRetentionDays,
            int backupRetentionDays) {}

    record MemberUser(ResourceId userId, String loginName, String displayName) {}

    record Member(
            ResourceId memberId,
            MemberUser user,
            String status,
            List<ResourceId> roleIds,
            long rowVersion) {}

    record MemberPage(List<Member> items, String nextCursor) {}

    record Role(ResourceId roleId, String code, String name, List<String> permissions) {}

    record Invitation(
            ResourceId memberId, String status, String invitationUrl, Instant expiresAt) {}

    record IssuedInvitation(ResourceId memberId, String token, Instant expiresAt) {}

    record InvitationResult(ResourceId memberId, ResourceId tenantId, String status) {}

    record Membership(ResourceId tenantId, ResourceId memberId, List<String> permissions) {}

    Membership membership(ResourceId userId, ResourceId tenantId);

    CurrentTenant currentTenant(ResourceId tenantId, ResourceId memberId);

    MemberPage members(
            ResourceId tenantId,
            ResourceId actorMemberId,
            String status,
            String keyword,
            String cursor,
            int pageSize);

    List<Role> roles(ResourceId tenantId, ResourceId actorMemberId);

    Invitation invite(
            ResourceId tenantId,
            ResourceId actorMemberId,
            String loginName,
            List<ResourceId> roleIds,
            String publicOrigin);

    Member updateMember(
            ResourceId tenantId,
            ResourceId actorMemberId,
            ResourceId targetMemberId,
            String status,
            long expectedRowVersion);

    Member replaceRoles(
            ResourceId tenantId,
            ResourceId actorMemberId,
            ResourceId targetMemberId,
            List<ResourceId> roleIds,
            long expectedRowVersion);

    InvitationResult accept(String token, String loginName, String password, String newPassword);
}
