package com.zhuxing.cskb.governance.domain.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.governance.domain.model.PriceSnapshot;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ModelCostPolicyTest {
    private final ModelCostPolicy policy = new ModelCostPolicy();

    private PriceSnapshot price(String input, String output) {
        return new PriceSnapshot(
                1,
                "a".repeat(64),
                "fixture-v1",
                "USD",
                new BigDecimal(input),
                new BigDecimal(output),
                0);
    }

    @Test
    void reservationAndActualUseExactDecimals() {
        var p = price("2.00000000", "8.00000000");
        assertEquals(new BigDecimal("0.01400000"), policy.reserveMaximum(3000, 1000, p));
        assertEquals(new BigDecimal("0.00760000"), policy.calculate(3000, 200, p));
        assertEquals(
                new BigDecimal("0.00640000"),
                policy.reserveMaximum(3000, 1000, p).subtract(policy.calculate(3000, 200, p)));
    }

    @Test
    void reserveRoundsUpWithoutRoundingActualUpUnconditionally() {
        var p = price("0.00000001", "0");
        assertEquals(new BigDecimal("0.00000001"), policy.reserveMaximum(1, 0, p));
        assertEquals(new BigDecimal("0.00000000"), policy.calculate(1, 0, p));
    }

    @Test
    void negativePricesTokensAndDecimalOverflowAreRejected() {
        assertEquals(
                ErrorCode.VALIDATION_ERROR,
                assertThrows(
                                BusinessException.class,
                                () -> policy.calculate(-1, 0, price("2", "8")))
                        .code());
        assertThrows(BusinessException.class, () -> policy.calculate(1, 0, price("-1", "0")));
        assertEquals(
                ErrorCode.QUOTA_EXCEEDED,
                assertThrows(
                                BusinessException.class,
                                () -> policy.calculate(Long.MAX_VALUE, 0, price("99999999", "8")))
                        .code());
        assertThrows(BusinessException.class, () -> GovernanceRules.tokens(Long.MAX_VALUE, 1));
    }

    @Test
    void zeroMeasuredUsageIsDifferentFromUnknownUsage() {
        assertEquals(new BigDecimal("0.00000000"), policy.calculate(0, 0, price("2", "8")));
        assertThrows(BusinessException.class, () -> policy.calculate(1, 0, null));
    }
}
