package com.zhuxing.cskb.common.error;

import java.util.Objects;

/** Only a fixed catalog message crosses a transport or logging boundary. */
public final class BusinessException extends RuntimeException {
    private final ErrorCode code;

    public BusinessException(ErrorCode code) {
        super(Objects.requireNonNull(code).name());
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}
