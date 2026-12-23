package com.zhuxing.cskb.governance.domain.policy;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.governance.domain.model.PriceSnapshot;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Snapshot v1: per-million units; reserve rounds up, recorded actual rounds half-up to 8 decimals.
 */
public class ModelCostPolicy {
    private static final BigDecimal MAXIMUM = new BigDecimal("9999999999.99999999");

    public BigDecimal calculate(long inputTokens, long outputTokens, PriceSnapshot price) {
        return amount(inputTokens, outputTokens, price, RoundingMode.HALF_UP);
    }

    public BigDecimal reserveMaximum(long inputTokens, long outputTokens, PriceSnapshot price) {
        return amount(inputTokens, outputTokens, price, RoundingMode.CEILING);
    }

    private BigDecimal amount(long input, long output, PriceSnapshot price, RoundingMode rounding) {
        if (input < 0
                || output < 0
                || price == null
                || price.schemaVersion() != 1
                || price.currency() == null
                || !price.currency().matches("[A-Z]{3}")
                || price.inputPerMillion() == null
                || price.outputPerMillion() == null
                || price.inputPerMillion().signum() < 0
                || price.outputPerMillion().signum() < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        BigDecimal value =
                price.inputPerMillion()
                        .multiply(BigDecimal.valueOf(input))
                        .add(price.outputPerMillion().multiply(BigDecimal.valueOf(output)))
                        .movePointLeft(6)
                        .setScale(8, rounding);
        if (value.compareTo(MAXIMUM) > 0) {
            throw new BusinessException(ErrorCode.QUOTA_EXCEEDED);
        }
        return value;
    }
}
