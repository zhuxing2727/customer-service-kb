package com.zhuxing.cskb.platform.infrastructure.observability;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** One atomic snapshot; failed/missing collectors expose NaN rather than healthy zeroes. */
public final class MetadataMetricsState {
    private record Snapshot(Map<String, Double> values, Instant successAt, boolean available) {}

    private final Clock clock;
    private final AtomicReference<Snapshot> current =
            new AtomicReference<>(new Snapshot(Map.of(), null, false));

    public MetadataMetricsState(Clock clock) {
        this.clock = clock;
    }

    public void refresh(GlobalMetadataMetricsAdapter adapter) {
        try {
            current.set(new Snapshot(adapter.read(), clock.instant(), true));
        } catch (Exception failure) {
            current.updateAndGet(old -> new Snapshot(old.values(), old.successAt(), false));
        }
    }

    public double value(String key) {
        Snapshot snapshot = current.get();
        if (!snapshot.available() || age(snapshot) > 90) {
            return Double.NaN;
        }
        return snapshot.values().getOrDefault(key, Double.NaN);
    }

    public double up() {
        Snapshot snapshot = current.get();
        return snapshot.available() && age(snapshot) <= 90 ? 1 : 0;
    }

    public double age() {
        return age(current.get());
    }

    private double age(Snapshot snapshot) {
        return snapshot.successAt() == null
                ? Double.NaN
                : Math.max(0, (clock.millis() - snapshot.successAt().toEpochMilli()) / 1000.0);
    }
}
