package com.zhuxing.cskb.boot.http.dto;

import com.zhuxing.cskb.common.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

public record ApiEnvelope<T>(
        String code, String message, T data, String requestId, Instant timestamp) {
    public static <T> ApiEnvelope<T> success(T data, String requestId, Clock clock) {
        return new ApiEnvelope<>(
                "OK", "成功", data, requestId, clock.instant().truncatedTo(ChronoUnit.MILLIS));
    }

    public static ApiEnvelope<Void> error(ErrorCode code, String requestId, Clock clock) {
        return new ApiEnvelope<>(
                code.name(),
                code.safeMessage(),
                null,
                requestId,
                clock.instant().truncatedTo(ChronoUnit.MILLIS));
    }
}
