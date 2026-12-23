package com.zhuxing.cskb.identity.application.service;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.validation.InputLimits;
import com.zhuxing.cskb.identity.api.IdentityFacade;
import com.zhuxing.cskb.identity.application.gateway.Passwords;
import com.zhuxing.cskb.identity.application.gateway.TenantDirectoryGateway;
import com.zhuxing.cskb.identity.domain.model.Account;
import com.zhuxing.cskb.identity.domain.model.LoginNames;
import com.zhuxing.cskb.identity.domain.repository.AccountRepository;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class IdentityService implements IdentityFacade {
    private final AccountRepository accounts;
    private final Passwords passwords;
    private final TenantDirectoryGateway directory;
    private final String dummyHash;

    public IdentityService(
            AccountRepository accounts, Passwords passwords, TenantDirectoryGateway directory) {
        this.accounts = accounts;
        this.directory = directory;
        this.passwords = passwords;
        this.dummyHash = passwords.hash(UUID.randomUUID().toString());
    }

    private User view(Account a) {
        return new User(
                a.id(),
                a.loginName(),
                a.displayName(),
                a.authVersion(),
                a.passwordChangeRequired());
    }

    public String normalizeLoginName(String login) {
        return LoginNames.normalize(login);
    }

    public User login(String login, String password) {
        String normalized = LoginNames.normalize(login);
        InputLimits.text(password, 256, true);
        Account account = accounts.byLogin(normalized);
        boolean match =
                passwords.matches(password, account == null ? dummyHash : account.passwordHash());
        if (!match || account == null || !account.status().equals("ACTIVE"))
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        accounts.recordLogin(account.id());
        return view(account);
    }

    public User current(ResourceId id) {
        Account account = accounts.byId(id);
        if (account == null || !account.status().equals("ACTIVE"))
            throw new BusinessException(ErrorCode.SESSION_EXPIRED);
        return view(account);
    }

    public List<Tenant> ownTenants(ResourceId id) {
        return directory.ownTenants(id);
    }

    private Account verify(ResourceId id, long version, String password) {
        Account account = accounts.byId(id);
        if (account == null
                || !account.status().equals("ACTIVE")
                || account.authVersion() != version)
            throw new BusinessException(ErrorCode.SESSION_EXPIRED);
        InputLimits.text(password, 256, true);
        if (!passwords.matches(password, account.passwordHash()))
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        return account;
    }

    public void changePassword(
            ResourceId id, long version, String oldPassword, String newPassword) {
        verify(id, version, oldPassword);
        InputLimits.text(newPassword, 256, true);
        if (newPassword.codePointCount(0, newPassword.length()) < 12
                || newPassword.getBytes(StandardCharsets.UTF_8).length > 72
                || newPassword.equals(oldPassword))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        if (!accounts.updatePassword(id, version, passwords.hash(newPassword)))
            throw new BusinessException(ErrorCode.SESSION_EXPIRED);
    }

    public void revokeAll(ResourceId id, long version, String password) {
        verify(id, version, password);
        if (!accounts.incrementVersion(id, version))
            throw new BusinessException(ErrorCode.SESSION_EXPIRED);
    }
}
