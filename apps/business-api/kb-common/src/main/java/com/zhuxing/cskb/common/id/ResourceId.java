package com.zhuxing.cskb.common.id;

import java.math.BigInteger;
import java.util.Objects;

/** Wire ID stays a canonical decimal string, including unsigned BIGINT values. */
public record ResourceId(String value) {
    private static final BigInteger MAX = new BigInteger("18446744073709551615");

    public ResourceId {
        Objects.requireNonNull(value, "value");
        if (!value.matches("[1-9][0-9]{0,19}") || new BigInteger(value).compareTo(MAX) > 0) {
            throw new IllegalArgumentException("INVALID_ID");
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
