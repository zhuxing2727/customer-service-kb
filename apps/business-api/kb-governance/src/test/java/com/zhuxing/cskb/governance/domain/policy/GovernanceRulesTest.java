package com.zhuxing.cskb.governance.domain.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.governance.domain.model.*;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class GovernanceRulesTest {
    private QuotaAccount quota() {
        return new QuotaAccount(
                "1",
                "TENANT",
                "1000",
                Instant.EPOCH,
                Instant.EPOCH.plusSeconds(86400),
                10,
                1000,
                new BigDecimal("10"),
                new BigDecimal("2"),
                new BigDecimal("3"),
                100,
                200,
                2,
                3,
                10,
                "USD",
                true,
                5);
    }

    @Test
    void capUsesSpentAndReservedTogetherInEveryUnit() {
        assertDoesNotThrow(
                () -> GovernanceRules.capacity(quota(), 700, new BigDecimal("5"), "USD"));
        assertThrows(
                BusinessException.class,
                () -> GovernanceRules.capacity(quota(), 701, BigDecimal.ZERO, "USD"));
        assertThrows(
                BusinessException.class,
                () -> GovernanceRules.capacity(quota(), 0, new BigDecimal("5.00000001"), "USD"));
        assertThrows(
                BusinessException.class,
                () -> GovernanceRules.capacity(quota(), 0, BigDecimal.ZERO, "EUR"));
    }

    @Test
    void loweringLimitsCannotHideOutstandingLiability() {
        assertThrows(
                BusinessException.class,
                () -> GovernanceRules.limits(quota(), 4, 1000, new BigDecimal("10"), 1));
        assertThrows(
                BusinessException.class,
                () -> GovernanceRules.limits(quota(), 10, 299, new BigDecimal("10"), 1));
        assertThrows(
                BusinessException.class,
                () -> GovernanceRules.limits(quota(), 10, 1000, new BigDecimal("4"), 1));
        assertDoesNotThrow(() -> GovernanceRules.limits(quota(), 5, 300, new BigDecimal("5"), 1));
    }

    @Test
    void typeSignatureRevisionAndActiveStatusAllMatter() {
        var p =
                new ControlledProfile(
                        "1",
                        "synthetic",
                        "EMBEDDING",
                        "fixture",
                        "fixture",
                        2,
                        8000,
                        null,
                        3,
                        "a".repeat(64),
                        "ACTIVE");
        assertDoesNotThrow(() -> GovernanceRules.profile(p, 2, "a".repeat(64), "QUERY_EMBEDDING"));
        assertThrows(
                BusinessException.class,
                () -> GovernanceRules.profile(p, 1, "a".repeat(64), "QUERY_EMBEDDING"));
        assertThrows(
                BusinessException.class,
                () -> GovernanceRules.profile(p, 2, "b".repeat(64), "QUERY_EMBEDDING"));
        assertThrows(
                BusinessException.class,
                () -> GovernanceRules.profile(p, 2, "a".repeat(64), "CHAT"));
        assertThrows(BusinessException.class, () -> GovernanceRules.owner(null, null));
    }
}
