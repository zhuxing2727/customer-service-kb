package com.zhuxing.cskb.platform.pagination;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.pagination.CursorPosition;
import com.zhuxing.cskb.common.pagination.CursorScope;
import com.zhuxing.cskb.common.pagination.CursorWindow;
import com.zhuxing.cskb.platform.infrastructure.pagination.HmacCursorCodec;
import java.time.*;
import org.junit.jupiter.api.Test;

class CursorCodecTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-04T00:00:00Z"), ZoneOffset.UTC);
    private final byte[] key =
            "01234567890123456789012345678901".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

    private CursorScope scope(String tenant, String member) {
        return new CursorScope(
                new TenantContext(new ResourceId(tenant), new ResourceId(member)), "a".repeat(64));
    }

    private CursorWindow window() {
        return new CursorWindow(
                new CursorPosition(clock.instant(), new ResourceId("9007199254740993")),
                new CursorPosition(clock.instant(), new ResourceId("18446744073709551615")));
    }

    @Test
    void largeUnsignedIdsRoundTripAndWindowHasUpperBound() {
        var codec = new HmacCursorCodec(key, clock, Duration.ofMinutes(15));
        assertEquals(
                window(),
                codec.decode(scope("1000", "11"), codec.encode(scope("1000", "11"), window())));
    }

    @Test
    void cursorCannotMoveBetweenTenantMemberOrQuery() {
        var codec = new HmacCursorCodec(key, clock, Duration.ofMinutes(15));
        String token = codec.encode(scope("1000", "11"), window());
        assertThrows(BusinessException.class, () -> codec.decode(scope("2000", "11"), token));
        assertThrows(BusinessException.class, () -> codec.decode(scope("1000", "12"), token));
        assertThrows(
                BusinessException.class,
                () ->
                        codec.decode(
                                new CursorScope(scope("1000", "11").tenant(), "b".repeat(64)),
                                token));
    }

    @Test
    void signatureTamperingExpiryAndOversizeAreRejected() {
        var codec = new HmacCursorCodec(key, clock, Duration.ofMinutes(15));
        String token = codec.encode(scope("1000", "11"), window());
        assertThrows(
                BusinessException.class,
                () ->
                        codec.decode(
                                scope("1000", "11"),
                                (token.startsWith("a") ? "b" : "a") + token.substring(1)));
        var later =
                new HmacCursorCodec(
                        key, Clock.offset(clock, Duration.ofMinutes(16)), Duration.ofMinutes(15));
        assertThrows(BusinessException.class, () -> later.decode(scope("1000", "11"), token));
        assertThrows(
                BusinessException.class, () -> codec.decode(scope("1000", "11"), "a".repeat(2049)));
    }
}
