package com.zhuxing.cskb.boot.telemetry;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Ordinary API admission SLI, separate from persisted turn/refusal/first-token SLIs. */
public final class AdmissionTelemetry {
    private final Map<String, Counter> counters;
    private final Map<String, Counter> reasons;
    private final Timer duration;

    public AdmissionTelemetry(MeterRegistry registry, String environment) {
        var tags =
                io.micrometer.core.instrument.Tags.of(
                        "environment", environment, "service", "java");
        counters =
                Map.of(
                        "success",
                                registry.counter(
                                        "cskb.admission.requests", tags.and("outcome", "success")),
                        "failure",
                                registry.counter(
                                        "cskb.admission.requests", tags.and("outcome", "failure")),
                        "excluded",
                                registry.counter(
                                        "cskb.admission.requests",
                                        tags.and("outcome", "excluded")));
        reasons =
                Map.of(
                        "capacity",
                                registry.counter(
                                        "cskb.admission.failures", tags.and("reason", "capacity")),
                        "dependency",
                                registry.counter(
                                        "cskb.admission.failures",
                                        tags.and("reason", "dependency")),
                        "other",
                                registry.counter(
                                        "cskb.admission.failures", tags.and("reason", "other")));
        duration = Timer.builder("cskb.api.duration").tags(tags).register(registry);
    }

    public void record(int status, String code, boolean failed, long elapsedNanos) {
        record(status, code, failed, elapsedNanos, true);
    }

    public void record(
            int status, String code, boolean failed, long elapsedNanos, boolean ordinaryApi) {
        String outcome;
        if (failed || status >= 500) {
            outcome = "failure";
            String reason =
                    "SERVICE_BUSY".equals(code)
                            ? "capacity"
                            : "DEPENDENCY_UNAVAILABLE".equals(code) ? "dependency" : "other";
            reasons.get(reason).increment();
        } else if (status == 409
                && java.util.Set.of(
                                "VERSION_CONFLICT",
                                "IDEMPOTENCY_CONFLICT",
                                "TURN_IN_PROGRESS",
                                "MIGRATION_FROZEN")
                        .contains(code == null ? "" : code)) {
            outcome = "success";
        } else if (java.util.Set.of(400, 401, 403, 404, 405, 413, 415, 422, 429).contains(status)) {
            outcome = "excluded";
        } else if (status >= 200 && status < 400) {
            outcome = "success";
        } else {
            outcome = "failure";
            reasons.get("other").increment();
        }
        counters.get(outcome).increment();
        if (ordinaryApi) {
            duration.record(Math.max(0, elapsedNanos), TimeUnit.NANOSECONDS);
        }
    }
}
