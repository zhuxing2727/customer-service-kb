package com.zhuxing.cskb.boot.security;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.identity.api.IdentityFacade;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public final class SessionGuard extends OncePerRequestFilter {
    private final IdentityFacade identity;
    private final Clock clock;
    private final SecurityErrors errors;
    private final DeviceDirectory devices;

    public SessionGuard(
            IdentityFacade identity, Clock clock, SecurityErrors errors, DeviceDirectory devices) {
        this.identity = identity;
        this.clock = clock;
        this.errors = errors;
        this.devices = devices;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            var session = request.getSession(false);
            Object uid = session == null ? null : session.getAttribute(SessionFields.USER);
            if (uid != null) {
                IdentityFacade.User user;
                try {
                    long born = Long.parseLong((String) session.getAttribute(SessionFields.BORN));
                    long version =
                            Long.parseLong((String) session.getAttribute(SessionFields.VERSION));
                    long now = clock.millis();
                    if (now - born >= 28_800_000 || born > now + 60_000)
                        throw new BusinessException(ErrorCode.SESSION_EXPIRED);
                    user = identity.current(new ResourceId((String) uid));
                    if (user.authVersion() != version)
                        throw new BusinessException(ErrorCode.SESSION_EXPIRED);
                    String device = (String) session.getAttribute(SessionFields.DEVICE);
                    if (device == null || devices.revoked(user.userId().value(), device))
                        throw new BusinessException(ErrorCode.SESSION_EXPIRED);
                } catch (BusinessException
                        | IllegalArgumentException
                        | NullPointerException
                        | ClassCastException e) {
                    session.invalidate();
                    throw new BusinessException(ErrorCode.SESSION_EXPIRED);
                }
                var context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
                SecurityContextHolder.setContext(context);
                String path = request.getRequestURI();
                if (user.passwordChangeRequired()
                        && !List.of(
                                        "/api/v1/auth/me",
                                        "/api/v1/auth/csrf",
                                        "/api/v1/auth/password",
                                        "/api/v1/auth/logout")
                                .contains(path)) {
                    errors.write(response, ErrorCode.PASSWORD_CHANGE_REQUIRED);
                    return;
                }
            }
            chain.doFilter(request, response);
        } catch (BusinessException e) {
            errors.write(response, e.code());
        } catch (DataAccessException e) {
            errors.write(response, ErrorCode.DEPENDENCY_UNAVAILABLE);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
