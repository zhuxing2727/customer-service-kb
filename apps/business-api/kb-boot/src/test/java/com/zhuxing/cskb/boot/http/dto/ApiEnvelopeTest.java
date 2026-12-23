package com.zhuxing.cskb.boot.http.dto;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class ApiEnvelopeTest {
    @Test
    void errorContainsOnlyCatalogCodeAndUtcMilliseconds() {
        var envelope =
                ApiEnvelope.error(
                        ErrorCode.DEPENDENCY_UNAVAILABLE,
                        "test",
                        Clock.fixed(Instant.parse("2026-12-04T10:11:12.123456Z"), ZoneOffset.UTC));
        assertNull(envelope.data());
        assertEquals("2026-12-04T10:11:12.123Z", envelope.timestamp().toString());
        assertEquals("DEPENDENCY_UNAVAILABLE", envelope.code());
    }
}
