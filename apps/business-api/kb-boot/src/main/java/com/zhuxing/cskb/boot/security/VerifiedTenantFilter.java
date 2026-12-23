package com.zhuxing.cskb.boot.security;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.identity.api.IdentityFacade;
import com.zhuxing.cskb.identity.api.TenantAdministration;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Collections;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Converts an untrusted selector into an explicit scope only after current MySQL membership
 * validation.
 */
public final class VerifiedTenantFilter extends OncePerRequestFilter {
    private final TenantAdministration administration;
    private final SecurityErrors errors;

    public VerifiedTenantFilter(TenantAdministration administration, SecurityErrors errors) {
        this.administration = administration;
        this.errors = errors;
    }

    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (path.equals("/api/v1/auth/accept-invitation")
                || path.startsWith("/api/v1/auth/")
                || path.equals("/actuator/health")) {
            chain.doFilter(request, response);
            return;
        }
        try {
            var headers = Collections.list(request.getHeaders("X-Tenant-Id"));
            if (headers.size() != 1) throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
            ResourceId tenant;
            try {
                tenant = new ResourceId(headers.getFirst());
            } catch (RuntimeException error) {
                throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
            }
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null
                    || !(authentication.getPrincipal() instanceof IdentityFacade.User user))
                throw new BusinessException(ErrorCode.AUTH_REQUIRED);
            var membership = administration.membership(user.userId(), tenant);
            if (membership == null) throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
            var parent = ExecutionContexts.current();
            if (parent == null) throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
            try (var scope =
                    ExecutionContexts.open(
                            new ExecutionContext(
                                    parent.request(),
                                    new TenantContext(
                                            tenant,
                                            membership.memberId(),
                                            membership.permissions())))) {
                chain.doFilter(request, response);
            }
        } catch (BusinessException error) {
            errors.write(response, error.code());
        } catch (org.springframework.dao.DataAccessException error) {
            errors.write(response, ErrorCode.DEPENDENCY_UNAVAILABLE);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
