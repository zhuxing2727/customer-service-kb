package com.zhuxing.cskb.identity.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.identity.domain.model.*;
import com.zhuxing.cskb.identity.domain.repository.TenantMemberRepository;
import com.zhuxing.cskb.identity.infrastructure.persistence.mapper.*;
import java.util.List;

public final class MybatisTenantMemberRepository implements TenantMemberRepository {
    private final TenantMemberMapper members;
    private final UserMapper users;
    private final IdGenerator ids;

    public MybatisTenantMemberRepository(
            TenantMemberMapper members, UserMapper users, IdGenerator ids) {
        this.members = members;
        this.users = users;
        this.ids = ids;
    }

    public boolean lockActiveTenant(ResourceId tenant) {
        return members.lockActiveTenant(tenant.value()) != null;
    }

    public boolean isManager(ResourceId tenant, ResourceId actor) {
        return members.isManager(tenant.value(), actor.value()) != null;
    }

    public TenantMember lockMember(ResourceId tenant, ResourceId member) {
        return model(members.findMember(tenant.value(), member.value(), true));
    }

    public TenantMember findMemberForUser(ResourceId tenant, ResourceId user) {
        return model(members.findMemberForUser(tenant.value(), user.value()));
    }

    public boolean isAdmin(ResourceId tenant, ResourceId member) {
        return members.isAdmin(tenant.value(), member.value()) != null;
    }

    public int countActiveAdmins(ResourceId tenant) {
        return members.countActiveAdmins(tenant.value());
    }

    public boolean rolesAreActive(ResourceId tenant, List<ResourceId> roles) {
        return members.countActiveRoles(tenant.value(), values(roles)) == roles.size();
    }

    public boolean rolesIncludeAdmin(ResourceId tenant, List<ResourceId> roles) {
        return members.countAdminRoles(tenant.value(), values(roles)) > 0;
    }

    public Account lockAccountByLogin(String login) {
        return model(users.lockByLogin(login));
    }

    public Account lockAccount(ResourceId user) {
        return model(users.lockById(user.value()));
    }

    public void createAccount(ResourceId user, String login, String passwordHash) {
        users.insertAccount(user.value(), login, passwordHash);
    }

    public void insertInvitation(
            ResourceId tenant, ResourceId member, ResourceId user, String tokenHash) {
        members.insertInvitation(member.value(), user.value(), tokenHash);
    }

    public void renewInvitation(ResourceId tenant, ResourceId member, String tokenHash) {
        members.renewInvitation(tenant.value(), member.value(), tokenHash);
    }

    public void replaceRoles(ResourceId tenant, ResourceId member, List<ResourceId> roles) {
        members.deleteRoles(tenant.value(), member.value());
        for (ResourceId role : roles)
            members.insertRole(ids.next().value(), member.value(), role.value());
    }

    public boolean disable(ResourceId tenant, ResourceId member, long version) {
        return members.disableMember(tenant.value(), member.value(), version) == 1;
    }

    public boolean incrementMemberVersion(ResourceId tenant, ResourceId member, long version) {
        return members.incrementMemberVersion(tenant.value(), member.value(), version) == 1;
    }

    public void incrementAccountVersion(ResourceId user) {
        users.incrementVersion(user.value());
    }

    public void incrementTenantEpoch(ResourceId tenant) {
        members.incrementTenantEpoch(tenant.value());
    }

    public MemberInvitation findInvitation(String hash) {
        return model(members.findInvitationByTokenHash(hash));
    }

    public MemberInvitation lockInvitation(ResourceId tenant, String hash) {
        return model(members.lockInvitation(tenant.value(), hash));
    }

    public void setAcceptedPassword(ResourceId user, String hash) {
        users.setAcceptedPassword(user.value(), hash);
    }

    public boolean activateInvitation(ResourceId tenant, ResourceId member) {
        return members.activateInvitation(tenant.value(), member.value()) == 1;
    }

    private static List<String> values(List<ResourceId> ids) {
        return ids.stream().map(ResourceId::value).toList();
    }

    private static TenantMember model(TenantMemberMapper.MemberRow row) {
        return row == null
                ? null
                : new TenantMember(
                        new ResourceId(row.memberId()),
                        new ResourceId(row.userId()),
                        row.loginName(),
                        row.displayName(),
                        row.status(),
                        row.version(),
                        row.createdAt());
    }

    private static Account model(UserMapper.AccountRow row) {
        return row == null
                ? null
                : new Account(
                        new ResourceId(row.id()),
                        row.loginName(),
                        row.displayName(),
                        row.passwordHash(),
                        row.status(),
                        row.authVersion(),
                        row.passwordChangeRequired());
    }

    private static MemberInvitation model(TenantMemberMapper.InvitationRow row) {
        return row == null
                ? null
                : new MemberInvitation(
                        new ResourceId(row.tenantId()),
                        new ResourceId(row.memberId()),
                        new ResourceId(row.userId()),
                        row.expiresAt());
    }
}
