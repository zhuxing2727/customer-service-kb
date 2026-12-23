package com.zhuxing.cskb.platform.infrastructure.idempotency;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CanonicalRequestTest {
    private final CanonicalRequest canonical = new CanonicalRequest(new ObjectMapper());

    @Test
    void nestedObjectsIgnoreKeyOrderButArrayOrderIsSignificant() {
        assertEquals(
                canonical.hash(Map.of("b", 2, "a", Map.of("z", 1, "c", 2))),
                canonical.hash(Map.of("a", Map.of("c", 2, "z", 1), "b", 2)));
        assertNotEquals(canonical.hash(List.of(1, 2)), canonical.hash(List.of(2, 1)));
        assertNotEquals(
                canonical.hash(Map.of("id", "9007199254740993")),
                canonical.hash(Map.of("id", "9007199254740992")));
    }

    @Test
    void rejectsExcessiveInputWithoutHashingAnUnboundedBody() {
        assertThrows(IllegalArgumentException.class, () -> canonical.hash("x".repeat(270000)));
        Object nested = "value";
        for (int i = 0; i < 35; i++) nested = List.of(nested);
        Object value = nested;
        assertThrows(IllegalArgumentException.class, () -> canonical.hash(value));
    }

    @Test
    void mismatchingRequestNeverReturnsSuccess() {
        var policy = new ReplayPolicy();
        assertDoesNotThrow(() -> policy.requireMatchingRequest("a".repeat(64), "a".repeat(64)));
        assertTrue(
                java.util.Set.of(ErrorCode.FEATURE_DISABLED, ErrorCode.IDEMPOTENCY_CONFLICT)
                        .contains(
                                assertThrows(
                                                BusinessException.class,
                                                () ->
                                                        policy.requireMatchingRequest(
                                                                "a".repeat(64), "b".repeat(64)))
                                        .code()));
    }
}
