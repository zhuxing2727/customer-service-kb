package com.zhuxing.cskb.boot.telemetry;

import com.zhuxing.cskb.conversation.application.gateway.ConversationTelemetry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Observes committed terminal events; never reads content or keeps per-turn identity state. */
public final class MicrometerConversationTelemetry implements ConversationTelemetry {
    private final MeterRegistry registry;
    private final Tags tags;
    private final Map<Outcome, Counter> terminals = new EnumMap<>(Outcome.class);
    private Map<String, Counter> turns;
    private Counter answerable;
    private Counter fast;

    public MicrometerConversationTelemetry(MeterRegistry registry, String environment) {
        this.registry = Objects.requireNonNull(registry);
        if (!Set.of("local", "test", "ci", "staging", "production").contains(environment)) {
            throw new IllegalArgumentException("METRICS_ENVIRONMENT_REQUIRED");
        }
        tags =
                Tags.of(
                        "environment",
                        "test".equals(environment) ? "ci" : environment,
                        "service",
                        "java");
    }

    @Override
    public synchronized void terminalCommitted(
            Outcome outcome, boolean successfulAnswerable, boolean firstEffectiveWithin5s) {
        Objects.requireNonNull(outcome);
        // Do not make a disconnected lifecycle look instrumented by pre-registering healthy zeroes.
        if (turns == null) {
            turns =
                    Map.of(
                            "success",
                                    registry.counter("cskb.turns", tags.and("outcome", "success")),
                            "failure",
                                    registry.counter("cskb.turns", tags.and("outcome", "failure")),
                            "excluded",
                                    registry.counter(
                                            "cskb.turns", tags.and("outcome", "excluded")));
        }
        String sli =
                switch (outcome) {
                    case SUCCESS, REFUSED -> "success";
                    case FAILURE, INTERRUPT -> "failure";
                    case CANCELLED -> "excluded";
                };
        turns.get(sli).increment();
        terminals
                .computeIfAbsent(
                        outcome,
                        key ->
                                registry.counter(
                                        "cskb.turn.terminal.events",
                                        tags.and(
                                                "terminal",
                                                key.name().toLowerCase(java.util.Locale.ROOT))))
                .increment();
        if (outcome == Outcome.SUCCESS && successfulAnswerable) {
            if (answerable == null) {
                answerable = registry.counter("cskb.successful.answerable.turns", tags);
                fast = registry.counter("cskb.first.effective.within.5s", tags);
            }
            answerable.increment();
            // Missing/late first-effective observations must arrive as false, never as duration=0.
            if (firstEffectiveWithin5s) {
                fast.increment();
            }
        }
    }
}
