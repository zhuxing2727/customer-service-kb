package com.zhuxing.cskb.identity.application.service;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.validation.InputLimits;
import com.zhuxing.cskb.identity.api.TenantAdministration;
import com.zhuxing.cskb.identity.application.gateway.*;
import com.zhuxing.cskb.identity.domain.model.*;
import com.zhuxing.cskb.identity.domain.policy.*;
import com.zhuxing.cskb.identity.domain.repository.TenantMemberRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import org.springframework.transaction.annotation.Transactional;

public class TenantAdministrationService implements TenantAdministration {
    private final TenantMemberRepository repository;
    private final TenantDirectoryGateway directory;
    private final Passwords passwords;
    private final TenantExecution execution;
    private final IdentityAuditGateway audit;
    private final IdGenerator ids;
    private final Clock clock;
    private final TenantAdminPolicy administrators;
    private final MemberTransitionPolicy transitions;

    public TenantAdministrationService(
            TenantMemberRepository repository,
            TenantDirectoryGateway directory,
            Passwords passwords,
            TenantExecution execution,
            IdentityAuditGateway audit,
            IdGenerator ids,
            Clock clock,
            TenantAdminPolicy administrators,
            MemberTransitionPolicy transitions) {
        this.repository = repository;
        this.directory = directory;
        this.passwords = passwords;
        this.execution = execution;
        this.audit = audit;
        this.ids = ids;
        this.clock = clock;
        this.administrators = administrators;
        this.transitions = transitions;
    }

    public Membership membership(ResourceId user, ResourceId tenant) {
        if (user == null) return null;
        return execution.within(tenant, null, () -> directory.membership(user, tenant));
    }

    private void manager(ResourceId tenant, ResourceId actor) {
        if (actor == null || !repository.isManager(tenant, actor)) throw unavailable();
    }

    private void lockForManager(ResourceId tenant, ResourceId actor) {
        if (!repository.lockActiveTenant(tenant)) throw unavailable();
        manager(tenant, actor);
    }

    public CurrentTenant currentTenant(ResourceId tenant, ResourceId member) {
        var result = directory.currentTenant(tenant, member);
        if (result == null) throw unavailable();
        return result;
    }

    public MemberPage members(
            ResourceId tenant,
            ResourceId actor,
            String status,
            String keyword,
            String cursor,
            int size) {
        manager(tenant, actor);
        InputLimits.pageSize(size);
        InputLimits.keyword(keyword);
        InputLimits.cursor(cursor);
        if (status != null && !Set.of("INVITED", "ACTIVE", "DISABLED").contains(status))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        return directory.members(tenant, actor, status, keyword, cursor, size);
    }

    public List<Role> roles(ResourceId tenant, ResourceId actor) {
        manager(tenant, actor);
        return directory.roles(tenant);
    }

    @Transactional(rollbackFor = Exception.class)
    public Invitation invite(
            ResourceId tenant,
            ResourceId actor,
            String login,
            List<ResourceId> roleIds,
            String origin) {
        lockForManager(tenant, actor);
        String normalized = LoginNames.normalize(login);
        InputLimits.ids(roleIds, 16);
        requireRoles(tenant, roleIds);
        var account = repository.lockAccountByLogin(normalized);
        boolean existing = account != null;
        ResourceId user = existing ? account.id() : ids.next();
        if (!existing) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            repository.createAccount(
                    user,
                    normalized,
                    passwords.hash(Base64.getUrlEncoder().withoutPadding().encodeToString(random)));
        }
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String token =
                (existing ? "e1." : "n1.")
                        + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        var member = repository.findMemberForUser(tenant, user);
        ResourceId memberId = member == null ? ids.next() : member.id();
        if (member == null) repository.insertInvitation(tenant, memberId, user, tokenHash(token));
        else {
            transitions.requireInvitable(member.status());
            repository.renewInvitation(tenant, memberId, tokenHash(token));
        }
        repository.replaceRoles(tenant, memberId, roleIds);
        repository.incrementTenantEpoch(tenant);
        audit.memberChanged(tenant, actor, memberId, "MEMBER_INVITED");
        return new Invitation(
                memberId,
                "INVITED",
                origin + "/invite#token=" + token,
                clock.instant().plus(Duration.ofHours(72)));
    }

    @Transactional(rollbackFor = Exception.class)
    public Member updateMember(
            ResourceId tenant, ResourceId actor, ResourceId target, String status, long version) {
        lockForManager(tenant, actor);
        if (!"DISABLED".equals(status) || version < 0)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var member = requireMember(tenant, target);
        transitions.requireVersion(member, version, true);
        administrators.requireRetainedAdministrator(
                repository.isAdmin(tenant, target), false, repository.countActiveAdmins(tenant));
        if (!repository.disable(tenant, target, version))
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        changed(tenant, actor, member, "MEMBER_STATUS_CHANGED");
        return directory.member(tenant, target);
    }

    @Transactional(rollbackFor = Exception.class)
    public Member replaceRoles(
            ResourceId tenant,
            ResourceId actor,
            ResourceId target,
            List<ResourceId> roleIds,
            long version) {
        lockForManager(tenant, actor);
        InputLimits.ids(roleIds, 16);
        if (version < 0) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        requireRoles(tenant, roleIds);
        var member = requireMember(tenant, target);
        transitions.requireVersion(member, version, false);
        administrators.requireRetainedAdministrator(
                repository.isAdmin(tenant, target),
                repository.rolesIncludeAdmin(tenant, roleIds),
                repository.countActiveAdmins(tenant));
        repository.replaceRoles(tenant, target, roleIds);
        if (!repository.incrementMemberVersion(tenant, target, version))
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        changed(tenant, actor, member, "MEMBER_ROLES_CHANGED");
        return directory.member(tenant, target);
    }

    private void changed(ResourceId tenant, ResourceId actor, TenantMember member, String action) {
        repository.incrementAccountVersion(member.userId());
        repository.incrementTenantEpoch(tenant);
        audit.memberChanged(tenant, actor, member.id(), action);
    }

    private TenantMember requireMember(ResourceId tenant, ResourceId id) {
        var member = repository.lockMember(tenant, id);
        if (member == null) throw unavailable();
        return member;
    }

    private void requireRoles(ResourceId tenant, List<ResourceId> roles) {
        if (roles.isEmpty()) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        if (!repository.rolesAreActive(tenant, roles)) throw unavailable();
    }

    @Transactional(rollbackFor = Exception.class)
    public InvitationResult accept(
            String token, String login, String password, String newPassword) {
        InputLimits.text(token, 512, true);
        boolean create = token.startsWith("n1.");
        boolean existing = token.startsWith("e1.");
        if (token.length() < 32 || (!create && !existing)) throw unavailable();
        boolean setPassword = newPassword != null;
        if (setPassword) validateNewPassword(newPassword);
        else {
            LoginNames.normalize(login);
            InputLimits.text(password, 256, true);
        }
        String hash = tokenHash(token);
        var lookup = repository.findInvitation(hash);
        if (lookup == null) throw unavailable();
        return execution.within(
                lookup.tenantId(),
                null,
                () -> {
                    if (!repository.lockActiveTenant(lookup.tenantId())) throw unavailable();
                    var invitation = repository.lockInvitation(lookup.tenantId(), hash);
                    if (invitation == null
                            || invitation.expiresAt() == null
                            || !invitation.expiresAt().isAfter(clock.instant()))
                        throw unavailable();
                    var account = repository.lockAccount(invitation.userId());
                    if (account == null || !account.status().equals("ACTIVE")) throw unavailable();
                    if (create && setPassword && login == null && password == null)
                        repository.setAcceptedPassword(account.id(), passwords.hash(newPassword));
                    else if (!existing
                            || setPassword
                            || login == null
                            || !account.loginName().equals(LoginNames.normalize(login))
                            || !passwords.matches(password, account.passwordHash()))
                        throw unavailable();
                    if (!repository.activateInvitation(
                            invitation.tenantId(), invitation.memberId())) throw unavailable();
                    repository.incrementTenantEpoch(invitation.tenantId());
                    audit.invitationAccepted(invitation.tenantId(), invitation.memberId());
                    return new InvitationResult(
                            invitation.memberId(), invitation.tenantId(), "ACTIVE");
                });
    }

    private static void validateNewPassword(String password) {
        InputLimits.text(password, 256, true);
        if (password.codePointCount(0, password.length()) < 12
                || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }

    private static String tokenHash(String token) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA256_UNAVAILABLE");
        }
    }

    private static BusinessException unavailable() {
        return new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
    }
}
