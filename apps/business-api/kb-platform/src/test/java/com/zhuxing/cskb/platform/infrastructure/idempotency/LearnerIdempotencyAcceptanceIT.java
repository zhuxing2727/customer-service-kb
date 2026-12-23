package com.zhuxing.cskb.platform.infrastructure.idempotency;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import org.junit.jupiter.api.Test;

/** Explicit learner acceptance, excluded from ordinary *Test discovery until H3 is implemented. */
class LearnerIdempotencyAcceptanceIT {
    @Test
    void mismatchingHashMustReturnTheFrozen409ConflictCode() {
        var policy = new ReplayPolicy();
        var error =
                assertThrows(
                        BusinessException.class,
                        () -> policy.requireMatchingRequest("a".repeat(64), "b".repeat(64)));
        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT, error.code());
        assertEquals(409, error.code().status());
    }

    @Test
    void sameHashIsAnAllowedReplay() {
        assertDoesNotThrow(
                () -> new ReplayPolicy().requireMatchingRequest("a".repeat(64), "a".repeat(64)));
    }
}
