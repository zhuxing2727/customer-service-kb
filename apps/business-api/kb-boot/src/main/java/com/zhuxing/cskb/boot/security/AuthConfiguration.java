package com.zhuxing.cskb.boot.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.boot.bootstrap.IdentityAuditAdapter;
import com.zhuxing.cskb.boot.bootstrap.IdentityTenantExecution;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.governance.api.AuditService;
import com.zhuxing.cskb.identity.api.IdentityFacade;
import com.zhuxing.cskb.identity.api.TenantAdministration;
import com.zhuxing.cskb.identity.application.gateway.*;
import com.zhuxing.cskb.identity.application.gateway.Passwords;
import com.zhuxing.cskb.identity.application.service.IdentityService;
import com.zhuxing.cskb.identity.application.service.TenantAdministrationService;
import com.zhuxing.cskb.identity.domain.policy.*;
import com.zhuxing.cskb.identity.domain.repository.TenantMemberRepository;
import com.zhuxing.cskb.identity.infrastructure.persistence.mapper.*;
import com.zhuxing.cskb.identity.infrastructure.persistence.query.MybatisTenantDirectory;
import com.zhuxing.cskb.identity.infrastructure.persistence.repository.JdbcAccountRepository;
import com.zhuxing.cskb.identity.infrastructure.persistence.repository.MybatisTenantMemberRepository;
import com.zhuxing.cskb.identity.infrastructure.security.BCryptPasswords;
import com.zhuxing.cskb.platform.api.CursorCodec;
import java.time.*;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.connection.*;
import org.springframework.data.redis.connection.lettuce.*;
import org.springframework.data.redis.core.*;
import org.springframework.data.redis.serializer.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.*;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.csrf.*;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.session.*;
import org.springframework.session.data.redis.config.annotation.web.http.EnableRedisHttpSession;
import org.springframework.session.web.http.*;

@Configuration
@ConditionalOnProperty(name = "CSKB_AUTH_ENABLED", havingValue = "true")
@EnableWebSecurity
@EnableRedisHttpSession(
        maxInactiveIntervalInSeconds = 1800,
        redisNamespace = "${CSKB_SESSION_NAMESPACE:cskb:session:${APP_ENV:local}}",
        flushMode = FlushMode.IMMEDIATE,
        saveMode = SaveMode.ON_SET_ATTRIBUTE)
public class AuthConfiguration {
    @Bean
    AuthSettings authSettings(Environment environment) {
        return new AuthSettings(environment);
    }

    @Bean
    Passwords accountPasswords() {
        return new BCryptPasswords();
    }

    @Bean
    TenantExecution identityTenantExecution() {
        return new IdentityTenantExecution();
    }

    @Bean
    TenantDirectoryGateway tenantDirectory(
            TenantMemberMapper mapper, CursorCodec cursors, TenantExecution execution) {
        return new MybatisTenantDirectory(mapper, cursors, execution);
    }

    @Bean
    TenantMemberRepository tenantMemberRepository(
            TenantMemberMapper mapper, UserMapper users, IdGenerator ids) {
        return new MybatisTenantMemberRepository(mapper, users, ids);
    }

    @Bean
    IdentityFacade identityFacade(
            DataSource source, Passwords passwords, TenantDirectoryGateway directory) {
        return new IdentityService(new JdbcAccountRepository(source), passwords, directory);
    }

    @Bean
    TenantAdministration tenantAdministration(
            TenantMemberRepository repository,
            TenantDirectoryGateway directory,
            Passwords passwords,
            TenantExecution execution,
            AuditService audits,
            IdGenerator ids,
            Clock clock) {
        return new TenantAdministrationService(
                repository,
                directory,
                passwords,
                execution,
                new IdentityAuditAdapter(audits, ids, clock),
                ids,
                clock,
                new TenantAdminPolicy(),
                new MemberTransitionPolicy());
    }

    @Bean
    LettuceConnectionFactory redisConnectionFactory(AuthSettings settings) {
        var server = new RedisStandaloneConfiguration(settings.redisHost, settings.redisPort);
        server.setUsername(settings.redisUser);
        server.setPassword(RedisPassword.of(settings.redisPassword));
        var builder =
                LettuceClientConfiguration.builder()
                        .commandTimeout(Duration.ofSeconds(2))
                        .shutdownTimeout(Duration.ZERO);
        if (settings.redisTls) builder.useSsl();
        return new LettuceConnectionFactory(server, builder.build());
    }

    @Bean
    StringRedisTemplate stringRedisTemplate(RedisConnectionFactory factory) {
        return new StringRedisTemplate(factory);
    }

    @Bean(name = "springSessionDefaultRedisSerializer")
    RedisSerializer<Object> sessionSerializer() {
        return new Jackson2JsonRedisSerializer<>(Object.class);
    }

    @Bean
    CookieSerializer cookieSerializer(AuthSettings settings) {
        var serializer = new DefaultCookieSerializer();
        serializer.setCookieName(settings.cookieName);
        serializer.setCookiePath("/");
        serializer.setUseHttpOnlyCookie(true);
        serializer.setUseSecureCookie(settings.secure);
        serializer.setSameSite("Lax");
        serializer.setUseBase64Encoding(false);
        return serializer;
    }

    @Bean
    LoginThrottle loginThrottle(StringRedisTemplate redis, AuthSettings settings) {
        return new LoginThrottle(redis, settings);
    }

    @Bean
    org.springframework.boot.actuate.health.HealthIndicator redisHealthIndicator(
            RedisConnectionFactory factory) {
        return () -> {
            try (var connection = factory.getConnection()) {
                return "PONG".equals(connection.ping())
                        ? org.springframework.boot.actuate.health.Health.up().build()
                        : org.springframework.boot.actuate.health.Health.down().build();
            } catch (RuntimeException e) {
                return org.springframework.boot.actuate.health.Health.down().build();
            }
        };
    }

    @Bean
    DeviceDirectory deviceDirectory(
            StringRedisTemplate redis,
            SessionRepository<? extends Session> sessions,
            AuthSettings settings,
            Clock clock) {
        return new DeviceDirectory(redis, sessions, settings, clock);
    }

    @Bean
    SecurityErrors securityErrors(ObjectMapper json, Clock clock) {
        return new SecurityErrors(json, clock);
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            IdentityFacade identity,
            TenantAdministration tenants,
            AuthSettings settings,
            SecurityErrors errors,
            DeviceDirectory devices,
            Clock clock)
            throws Exception {
        http.securityMatcher("/api/**", "/internal/**")
                .securityContext(
                        c -> c.securityContextRepository(new NullSecurityContextRepository()))
                .requestCache(c -> c.requestCache(new NullRequestCache()))
                .csrf(
                        c ->
                                c.csrfTokenRepository(new StringSessionCsrfRepository())
                                        .csrfTokenRequestHandler(
                                                new CsrfTokenRequestAttributeHandler()))
                .authorizeHttpRequests(
                        c ->
                                c.requestMatchers(
                                                "/api/v1/auth/csrf",
                                                "/api/v1/auth/login",
                                                "/api/v1/auth/accept-invitation")
                                        .permitAll()
                                        .requestMatchers("/internal/**")
                                        .denyAll()
                                        .anyRequest()
                                        .authenticated())
                .exceptionHandling(
                        c ->
                                c.authenticationEntryPoint(
                                                (req, res, e) ->
                                                        errors.write(res, ErrorCode.AUTH_REQUIRED))
                                        .accessDeniedHandler(
                                                (req, res, e) ->
                                                        errors.write(
                                                                res,
                                                                e instanceof CsrfException
                                                                        ? ErrorCode.CSRF_INVALID
                                                                        : ErrorCode
                                                                                .RESOURCE_UNAVAILABLE)))
                .formLogin(c -> c.disable())
                .httpBasic(c -> c.disable())
                .logout(c -> c.disable());
        http.addFilterBefore(new OriginGuard(settings, errors), CsrfFilter.class);
        var sessionGuard = new SessionGuard(identity, clock, errors, devices);
        http.addFilterBefore(sessionGuard, AnonymousAuthenticationFilter.class);
        http.addFilterAfter(new VerifiedTenantFilter(tenants, errors), sessionGuard.getClass());
        return http.build();
    }
}
