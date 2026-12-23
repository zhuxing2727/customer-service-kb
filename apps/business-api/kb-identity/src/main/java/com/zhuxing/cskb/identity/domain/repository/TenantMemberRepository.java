package com.zhuxing.cskb.identity.domain.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.identity.domain.model.*;
import java.util.List;

public interface TenantMemberRepository {
    boolean lockActiveTenant(ResourceId tenant);

    boolean isManager(ResourceId tenant, ResourceId actor);

    TenantMember lockMember(ResourceId tenant, ResourceId member);

    TenantMember findMemberForUser(ResourceId tenant, ResourceId user);

    boolean isAdmin(ResourceId tenant, ResourceId member);

    int countActiveAdmins(ResourceId tenant);

    boolean rolesAreActive(ResourceId tenant, List<ResourceId> roles);

    boolean rolesIncludeAdmin(ResourceId tenant, List<ResourceId> roles);

    Account lockAccountByLogin(String login);

    Account lockAccount(ResourceId user);

    void createAccount(ResourceId user, String login, String passwordHash);

    void insertInvitation(ResourceId tenant, ResourceId member, ResourceId user, String tokenHash);

    void renewInvitation(ResourceId tenant, ResourceId member, String tokenHash);

    void replaceRoles(ResourceId tenant, ResourceId member, List<ResourceId> roles);

    boolean disable(ResourceId tenant, ResourceId member, long version);

    boolean incrementMemberVersion(ResourceId tenant, ResourceId member, long version);

    void incrementAccountVersion(ResourceId user);

    void incrementTenantEpoch(ResourceId tenant);

    MemberInvitation findInvitation(String tokenHash);

    MemberInvitation lockInvitation(ResourceId tenant, String tokenHash);

    void setAcceptedPassword(ResourceId user, String passwordHash);

    boolean activateInvitation(ResourceId tenant, ResourceId member);
}
