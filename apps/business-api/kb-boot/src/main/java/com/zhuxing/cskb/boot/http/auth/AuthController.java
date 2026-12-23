package com.zhuxing.cskb.boot.http.auth;

import com.zhuxing.cskb.boot.http.RequestMetadataProvider;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.boot.security.*;
import com.zhuxing.cskb.boot.security.DeviceDirectory;
import com.zhuxing.cskb.boot.security.LoginThrottle;
import com.zhuxing.cskb.boot.security.SessionFields;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.identity.api.IdentityFacade;
import com.zhuxing.cskb.identity.api.TenantAdministration;
import jakarta.servlet.http.*;
import java.time.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
@ConditionalOnProperty(name = "CSKB_AUTH_ENABLED", havingValue = "true")
public class AuthController {
    public record Login(String loginName, String password) {}

    public record PasswordChange(String oldPassword, String newPassword) {}

    public record LogoutAll(String currentPassword, String secondFactorCode) {}

    public record UserSummary(ResourceId userId, String loginName, String displayName) {}

    public record LoginResult(
            UserSummary user, Instant expiresAt, boolean passwordChangeRequired) {}

    public record CurrentUser(
            UserSummary user,
            List<IdentityFacade.Tenant> tenants,
            boolean passwordChangeRequired) {}

    private final IdentityFacade identity;
    private final LoginThrottle throttle;
    private final DeviceDirectory devices;
    private final Clock clock;
    private final RequestMetadataProvider requestMetadata;
    private final IdGenerator ids;
    private final TenantAdministration tenants;

    public AuthController(
            IdentityFacade identity,
            LoginThrottle throttle,
            DeviceDirectory devices,
            Clock clock,
            RequestMetadataProvider requestMetadata,
            IdGenerator ids,
            TenantAdministration tenants) {
        this.identity = identity;
        this.throttle = throttle;
        this.devices = devices;
        this.clock = clock;
        this.requestMetadata = requestMetadata;
        this.ids = ids;
        this.tenants = tenants;
    }

    private <T> ApiEnvelope<T> ok(T value) {
        return ApiEnvelope.success(value, requestMetadata.requestId(), clock);
    }

    private UserSummary summary(IdentityFacade.User user) {
        return new UserSummary(user.userId(), user.loginName(), user.displayName());
    }

    private IdentityFacade.User user() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof IdentityFacade.User account))
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        return account;
    }

    @GetMapping("/csrf")
    public ApiEnvelope<Map<String, String>> csrf(HttpServletRequest request) {
        CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return ok(Map.of("token", token.getToken()));
    }

    @PostMapping("/login")
    public ApiEnvelope<LoginResult> login(@RequestBody Login command, HttpServletRequest request) {
        String normalized = identity.normalizeLoginName(command.loginName());
        throttle.check(normalized, request.getRemoteAddr());
        var user = identity.login(normalized, command.password());
        var old = request.getSession(false);
        if (old != null) old.invalidate();
        var session = request.getSession(true);
        session.setMaxInactiveInterval(1800);
        String device = ids.next().value();
        session.setAttribute(SessionFields.USER, user.userId().value());
        session.setAttribute(SessionFields.VERSION, Long.toString(user.authVersion()));
        session.setAttribute(SessionFields.BORN, Long.toString(clock.millis()));
        session.setAttribute(SessionFields.DEVICE, device);
        String agent = request.getHeader("User-Agent");
        String description =
                agent == null
                        ? "Browser"
                        : agent.contains("Edg/")
                                ? "Edge"
                                : agent.contains("Firefox/")
                                        ? "Firefox"
                                        : agent.contains("Chrome/") ? "Chrome" : "Browser";
        session.setAttribute(SessionFields.SUMMARY, description);
        devices.register(user.userId().value(), device, session.getId());
        return ok(
                new LoginResult(
                        summary(user),
                        clock.instant().plus(Duration.ofMinutes(30)),
                        user.passwordChangeRequired()));
    }

    @GetMapping("/me")
    public ApiEnvelope<CurrentUser> me() {
        var user = user();
        return ok(
                new CurrentUser(
                        summary(user),
                        identity.ownTenants(user.userId()),
                        user.passwordChangeRequired()));
    }

    @GetMapping("/sessions")
    public ApiEnvelope<Map<String, Object>> sessions(HttpServletRequest request) {
        var user = user();
        return ok(
                Map.of(
                        "items",
                        devices.list(user.userId().value(), request.getSession(false).getId())));
    }

    @DeleteMapping("/sessions/{sessionId}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable String sessionId, HttpServletRequest request) {
        var user = user();
        var session = request.getSession(false);
        String current = (String) session.getAttribute(SessionFields.DEVICE);
        devices.revoke(user.userId().value(), new ResourceId(sessionId));
        if (sessionId.equals(current)) session.invalidate();
    }

    @PostMapping("/logout")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) {
            devices.forget(
                    user().userId().value(), (String) session.getAttribute(SessionFields.DEVICE));
            session.invalidate();
        }
    }

    @PostMapping("/logout-all")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void logoutAll(@RequestBody LogoutAll command, HttpServletRequest request) {
        var user = user();
        if (command.currentPassword() == null)
            throw new BusinessException(
                    command.secondFactorCode() == null
                            ? ErrorCode.VALIDATION_ERROR
                            : ErrorCode.FEATURE_DISABLED);
        identity.revokeAll(user.userId(), user.authVersion(), command.currentPassword());
        devices.revokeAll(user.userId().value());
        request.getSession(false).invalidate();
    }

    @PutMapping("/password")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void password(@RequestBody PasswordChange command, HttpServletRequest request) {
        var user = user();
        identity.changePassword(
                user.userId(), user.authVersion(), command.oldPassword(), command.newPassword());
        devices.revokeAll(user.userId().value());
        request.getSession(false).invalidate();
    }

    public record AcceptInvitation(
            String token, String loginName, String password, String newPassword) {}

    public record InvitationAccepted(ResourceId memberId, ResourceId tenantId, String status) {}

    @PostMapping("/accept-invitation")
    public ApiEnvelope<InvitationAccepted> acceptInvitation(@RequestBody AcceptInvitation request) {
        boolean first = request.newPassword() != null;
        if (first == (request.password() != null))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var result =
                tenants.accept(
                        request.token(),
                        request.loginName(),
                        request.password(),
                        request.newPassword());
        return ok(new InvitationAccepted(result.memberId(), result.tenantId(), result.status()));
    }
}
