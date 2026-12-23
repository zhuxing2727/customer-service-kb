package com.zhuxing.cskb.boot.bootstrap;

import com.zhuxing.cskb.boot.telemetry.AdmissionTelemetry;
import com.zhuxing.cskb.boot.telemetry.MetricsAccess;
import com.zhuxing.cskb.boot.telemetry.TelemetryFilter;
import com.zhuxing.cskb.platform.infrastructure.observability.GlobalMetadataMetricsAdapter;
import com.zhuxing.cskb.platform.infrastructure.observability.MetadataMetricsState;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableWebSecurity
public class BackendTelemetryConfiguration {
    private String environment(Environment env) {
        String name = env.getProperty("APP_ENV", "local");
        if (!Set.of("local", "test", "ci", "staging", "production").contains(name)) {
            throw new IllegalArgumentException("METRICS_ENVIRONMENT_REQUIRED");
        }
        return "test".equals(name) ? "ci" : name;
    }

    @Bean
    MetricsAccess metricsAccess(Environment env) {
        if (!"/actuator".equals(env.getProperty("management.endpoints.web.base-path", "/actuator"))
                || !"prometheus"
                        .equals(
                                env.getProperty(
                                        "management.endpoints.web.path-mapping.prometheus",
                                        "prometheus"))
                || env.containsProperty("management.server.port")) {
            throw new IllegalArgumentException(
                    "METRICS_REQUIRES_DEFAULT_PATH_AND_APPLICATION_PORT");
        }
        return new MetricsAccess(env.getProperty("CSKB_METRICS_TOKEN"));
    }

    @Bean
    @Order(-100)
    SecurityFilterChain metricsSecurity(HttpSecurity http, MetricsAccess access) throws Exception {
        http.securityMatcher("/actuator/prometheus", "/actuator/prometheus/**")
                .csrf(c -> c.disable())
                .sessionManagement(c -> c.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable())
                .securityContext(c -> c.disable())
                .authorizeHttpRequests(
                        c ->
                                c.anyRequest()
                                        .access(
                                                (authentication, context) ->
                                                        new AuthorizationDecision(
                                                                access.allows(
                                                                        context.getRequest()))))
                .exceptionHandling(
                        c ->
                                c.authenticationEntryPoint(
                                                (request, response, error) ->
                                                        response.setStatus(403))
                                        .accessDeniedHandler(
                                                (request, response, error) ->
                                                        response.setStatus(403)))
                .formLogin(c -> c.disable())
                .httpBasic(c -> c.disable())
                .logout(c -> c.disable());
        return http.build();
    }

    @Bean
    AdmissionTelemetry admissionTelemetry(MeterRegistry registry, Environment env) {
        return new AdmissionTelemetry(registry, environment(env));
    }

    @Bean
    FilterRegistrationBean<TelemetryFilter> telemetryFilter(AdmissionTelemetry telemetry) {
        var registration = new FilterRegistrationBean<>(new TelemetryFilter(telemetry));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 5);
        registration.setAsyncSupported(true);
        registration.addUrlPatterns("/api/*");
        return registration;
    }

    @Bean
    MetadataMetricsState metadataMetricsState(
            MeterRegistry registry, Environment env, Clock clock) {
        var state = new MetadataMetricsState(clock);
        var tags = Tags.of("environment", environment(env), "service", "java");
        Map<String, String> gauges =
                Map.ofEntries(
                        Map.entry("cskb_outbox_oldest_pending_seconds", "outbox_age"),
                        Map.entry("cskb_queue_oldest_seconds", "queue_age"),
                        Map.entry("cskb_unknown_oldest_seconds", "unknown_age"),
                        Map.entry("cskb_expired_slots", "expired_slots"),
                        Map.entry("cskb_ledger_lag_seconds", "ledger_lag"),
                        Map.entry("cskb_ledger_unconfirmed_requests", "ledger_unconfirmed"),
                        Map.entry("cskb_deletion_oldest_seconds", "deletion_age"),
                        Map.entry("cskb_deletion_overdue_requests", "deletion_overdue"),
                        Map.entry("cskb_orphan_active_builds", "orphan_builds"));
        gauges.forEach(
                (name, field) ->
                        Gauge.builder(name, state, s -> s.value(field))
                                .tags(tags)
                                .register(registry));
        for (String purpose : Set.of("chat", "embedding", "rerank", "rewrite")) {
            Gauge.builder("cskb_unknown_reservations", state, s -> s.value("unknown_" + purpose))
                    .tags(tags.and("purpose", purpose))
                    .register(registry);
        }
        Gauge.builder("cskb_metadata_collector_up", state, MetadataMetricsState::up)
                .tags(tags)
                .register(registry);
        Gauge.builder("cskb_metadata_snapshot_age_seconds", state, MetadataMetricsState::age)
                .tags(tags)
                .register(registry);
        return state;
    }

    @Bean(destroyMethod = "shutdownNow")
    ScheduledExecutorService metadataMetricsPoller(
            ObjectProvider<DataSource> sources, MetadataMetricsState state) {
        var executor =
                Executors.newSingleThreadScheduledExecutor(
                        runnable -> {
                            var thread = new Thread(runnable, "cskb-metadata-metrics");
                            thread.setDaemon(true);
                            return thread;
                        });
        executor.scheduleWithFixedDelay(
                () -> {
                    try {
                        DataSource source = sources.getIfAvailable();
                        if (source != null) {
                            state.refresh(new GlobalMetadataMetricsAdapter(source));
                        }
                    } catch (RuntimeException lookupFailure) {
                        // A later poll can recover; stale snapshot ages out instead of killing the
                        // poller.
                    }
                },
                1,
                30,
                TimeUnit.SECONDS);
        return executor;
    }
}
