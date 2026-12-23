package com.zhuxing.cskb.platform.infrastructure.id;

import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/** One generator per uniquely allocated node; clock rollback fails rather than duplicating IDs. */
public final class SnowflakeIdGenerator implements IdGenerator {
    private static final long EPOCH = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
    private final Clock clock;
    private final int node;
    private final java.util.function.LongConsumer timeFence;
    private long previous = -1;
    private int sequence;

    public SnowflakeIdGenerator(Clock clock, int node) {
        this(clock, node, millis -> {});
    }

    public SnowflakeIdGenerator(Clock clock, int node, java.util.function.LongConsumer timeFence) {
        this.clock = Objects.requireNonNull(clock);
        this.timeFence = Objects.requireNonNull(timeFence);
        if (node < 0 || node > 1023) throw new IllegalArgumentException("INVALID_NODE_ID");
        this.node = node;
    }

    @Override
    public synchronized ResourceId next() {
        long wallClock = clock.millis();
        long now = wallClock - EPOCH;
        if (now < 0 || now >= (1L << 41)) throw new IllegalStateException("ID_CLOCK_OUT_OF_RANGE");
        if (now < previous) throw new IllegalStateException("ID_CLOCK_MOVED_BACKWARD");
        int candidate = now == previous ? sequence + 1 : 0;
        if (now == 0 && node == 0 && candidate == 0) candidate = 1;
        if (candidate > 4095) throw new IllegalStateException("ID_CAPACITY_EXHAUSTED");
        timeFence.accept(wallClock);
        previous = now;
        sequence = candidate;
        return new ResourceId(Long.toString((now << 22) | ((long) node << 12) | sequence));
    }
}
