package com.zhuxing.cskb.common.validation;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;

/** Length means Unicode code points, as in JSON Schema maxLength. */
public final class InputLimits {
    private InputLimits() {}

    public static String text(String value, int maximum, boolean required) {
        if (value == null) {
            if (required) invalid();
            return null;
        }
        if ((required && value.isBlank()) || value.codePointCount(0, value.length()) > maximum)
            invalid();
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (Character.isHighSurrogate(ch)) {
                if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(++i)))
                    invalid();
            } else if (Character.isLowSurrogate(ch)) invalid();
        }
        return value;
    }

    public static int pageSize(Integer size) {
        int value = size == null ? 20 : size;
        if (value < 1 || value > 100) invalid();
        return value;
    }

    public static String keyword(String text) {
        return text(text, 100, false);
    }

    public static String question(String text) {
        return text(text, 2000, true);
    }

    public static String cursor(String text) {
        return text(text, 2048, false);
    }

    public static java.util.List<ResourceId> ids(java.util.List<ResourceId> values, int maximum) {
        if (values == null
                || values.isEmpty()
                || values.size() > maximum
                || values.stream().anyMatch(java.util.Objects::isNull)
                || new java.util.HashSet<>(values).size() != values.size()) invalid();
        return java.util.List.copyOf(values);
    }

    private static void invalid() {
        throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
}
