package com.zhuxing.cskb.boot.security;

import com.zhuxing.cskb.common.error.ErrorCode;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.net.URI;
import java.util.Set;
import org.springframework.web.filter.OncePerRequestFilter;

public final class OriginGuard extends OncePerRequestFilter {
    private final AuthSettings settings;
    private final SecurityErrors errors;

    public OriginGuard(AuthSettings settings, SecurityErrors errors) {
        this.settings = settings;
        this.errors = errors;
    }

    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!Set.of("GET", "HEAD", "OPTIONS", "TRACE").contains(request.getMethod())) {
            var origins = java.util.Collections.list(request.getHeaders("Origin"));
            if (origins.size() > 1) {
                errors.write(response, ErrorCode.CSRF_INVALID);
                return;
            }
            String origin = request.getHeader("Origin");
            if (origin == null) {
                try {
                    var uri = URI.create(request.getHeader("Referer"));
                    origin = uri.getScheme() + "://" + uri.getRawAuthority();
                } catch (RuntimeException ignored) {
                }
            }
            if (!settings.origin.equals(origin)) {
                errors.write(response, ErrorCode.CSRF_INVALID);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
