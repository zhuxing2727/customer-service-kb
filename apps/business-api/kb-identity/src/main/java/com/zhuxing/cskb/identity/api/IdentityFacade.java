package com.zhuxing.cskb.identity.api;

import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

public interface IdentityFacade {
    record User(
            ResourceId userId,
            String loginName,
            String displayName,
            long authVersion,
            boolean passwordChangeRequired) {}

    record Tenant(
            ResourceId tenantId, String name, ResourceId memberId, List<String> permissions) {}

    String normalizeLoginName(String loginName);

    User login(String loginName, String password);

    User current(ResourceId userId);

    List<Tenant> ownTenants(ResourceId userId);

    void changePassword(
            ResourceId userId, long expectedVersion, String oldPassword, String newPassword);

    void revokeAll(ResourceId userId, long expectedVersion, String currentPassword);
}
