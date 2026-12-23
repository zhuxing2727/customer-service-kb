package com.zhuxing.cskb.boot.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.platform.api.ServiceTokens;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.security.HmacServiceTokens;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@ConditionalOnProperty(name = "CSKB_INTERNAL_ENABLED", havingValue = "true")
public class InternalSecurityConfiguration {
    @Bean
    ServiceTokens serviceTokens(Environment env, Clock clock, ObjectMapper json) {
        return new HmacServiceTokens(
                env.getRequiredProperty("CSKB_SERVICE_JWT_SECRET"), clock, json);
    }

    @Bean
    @Order(0)
    SecurityFilterChain internalSecurity(
            HttpSecurity http,
            ServiceTokens tokens,
            ObjectMapper json,
            Clock clock,
            Environment env)
            throws Exception {
        var errors = new SecurityErrors(json, clock);
        boolean tlsRequired =
                List.of("staging", "production").contains(env.getProperty("APP_ENV", "local"));
        http.securityMatcher("/internal/**")
                .csrf(c -> c.disable())
                .sessionManagement(
                        c ->
                                c.sessionCreationPolicy(
                                        org.springframework.security.config.http
                                                .SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable())
                .authorizeHttpRequests(c -> c.anyRequest().authenticated())
                .exceptionHandling(
                        c ->
                                c.authenticationEntryPoint(
                                        (req, res, ex) ->
                                                errors.write(res, ErrorCode.AUTH_REQUIRED)))
                .addFilterBefore(
                        new OncePerRequestFilter() {
                            protected void doFilterInternal(
                                    HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
                                    throws ServletException, IOException {
                                java.util.Map<String, Object> claims;
                                try {
                                    if (tlsRequired && !request.isSecure())
                                        throw new IllegalArgumentException();
                                    var values =
                                            java.util.Collections.list(
                                                    request.getHeaders("Authorization"));
                                    if (values.size() != 1
                                            || !values.getFirst().startsWith("Bearer "))
                                        throw new IllegalArgumentException();
                                    claims =
                                            tokens.verify(
                                                    values.getFirst().substring(7), "cskb-java");
                                    String required =
                                            request.getRequestURI()
                                                            .startsWith("/internal/v1/ingest-jobs/")
                                                    ? "ingest:control"
                                                    : "model:call";
                                    if (!(claims.get("scope") instanceof List<?> scopes)
                                            || !scopes.contains(required)
                                            || !claims.get("sub").equals("cskb-worker"))
                                        throw new IllegalArgumentException();
                                } catch (IllegalArgumentException ex) {
                                    errors.write(response, ErrorCode.AUTH_REQUIRED);
                                    return;
                                }
                                var context = ExecutionContexts.current();
                                if (context == null) {
                                    errors.write(response, ErrorCode.DEPENDENCY_UNAVAILABLE);
                                    return;
                                }
                                request.setAttribute(
                                        "cskb.serviceClaims", json.valueToTree(claims));
                                var authentication =
                                        UsernamePasswordAuthenticationToken.authenticated(
                                                claims, null, List.of());
                                SecurityContextHolder.getContext()
                                        .setAuthentication(authentication);
                                try (var ignored =
                                        ExecutionContexts.open(
                                                context.withTenant(
                                                        new TenantContext(
                                                                new ResourceId(
                                                                        (String)
                                                                                claims.get(
                                                                                        "tenantId")),
                                                                null)))) {
                                    chain.doFilter(request, response);
                                } finally {
                                    SecurityContextHolder.clearContext();
                                }
                            }
                        },
                        AnonymousAuthenticationFilter.class);
        return http.build();
    }
}
