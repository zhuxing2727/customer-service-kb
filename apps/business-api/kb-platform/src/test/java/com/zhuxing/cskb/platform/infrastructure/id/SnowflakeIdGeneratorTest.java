package com.zhuxing.cskb.platform.infrastructure.id;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

class SnowflakeIdGeneratorTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-04T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void sameMillisecondIsUniqueAndCapacityFailsWithoutWaiting() {
        var generator = new SnowflakeIdGenerator(clock, 1);
        var ids = new HashSet<String>();
        for (int index = 0; index < 4096; index++) assertTrue(ids.add(generator.next().value()));
        assertThrows(IllegalStateException.class, generator::next);
    }

    @Test
    void differentNodesGenerateDifferentIds() {
        assertNotEquals(
                new SnowflakeIdGenerator(clock, 1).next(),
                new SnowflakeIdGenerator(clock, 2).next());
    }

    @Test
    void clockBeforeEpochAndInvalidNodeAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new SnowflakeIdGenerator(clock, 1024));
        assertThrows(
                IllegalStateException.class,
                () ->
                        new SnowflakeIdGenerator(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), 1)
                                .next());
    }

    @Test
    void backwardClockNeverCreatesDuplicateIds() {
        var instant = new java.util.concurrent.atomic.AtomicReference<>(clock.instant());
        var mutable =
                new Clock() {
                    public java.time.ZoneId getZone() {
                        return ZoneOffset.UTC;
                    }

                    public Clock withZone(java.time.ZoneId zone) {
                        return this;
                    }

                    public Instant instant() {
                        return instant.get();
                    }
                };
        var generator = new SnowflakeIdGenerator(mutable, 1);
        var first = generator.next();
        instant.set(instant.get().minusMillis(1));
        assertThrows(IllegalStateException.class, generator::next);
        instant.set(instant.get().plusMillis(1));
        assertNotEquals(first, generator.next());
    }
}
