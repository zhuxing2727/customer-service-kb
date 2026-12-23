package com.zhuxing.cskb.boot.http;

import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.logging.SafeEvents;
import java.time.Clock;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public final class ApiExceptionHandler {
    private final Clock clock;

    public ApiExceptionHandler(Clock clock) {
        this.clock = clock;
    }

    private ResponseEntity<ApiEnvelope<Void>> response(ErrorCode code, int status) {
        var context = ExecutionContexts.current();
        String requestId =
                context == null ? UUID.randomUUID().toString() : context.request().requestId();
        SafeEvents.requestFailed(code);
        var response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
        if (code == ErrorCode.RATE_LIMITED) response.header(HttpHeaders.RETRY_AFTER, "60");
        return response.body(ApiEnvelope.error(code, requestId, clock));
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ApiEnvelope<Void>> business(BusinessException error) {
        return response(error.code(), error.code().status());
    }

    @ExceptionHandler(BodyLimitExceeded.class)
    ResponseEntity<ApiEnvelope<Void>> tooLarge() {
        return response(ErrorCode.REQUEST_TOO_LARGE, 413);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiEnvelope<Void>> unreadable(HttpMessageNotReadableException error) {
        Throwable cause = error;
        for (int i = 0; i < 16 && cause != null; i++, cause = cause.getCause())
            if (cause instanceof BodyLimitExceeded) return tooLarge();
        return response(ErrorCode.VALIDATION_ERROR, 400);
    }

    @ExceptionHandler({
        MethodArgumentTypeMismatchException.class,
        ServletRequestBindingException.class,
        MethodArgumentNotValidException.class,
        IllegalArgumentException.class
    })
    ResponseEntity<ApiEnvelope<Void>> validation() {
        return response(ErrorCode.VALIDATION_ERROR, 400);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiEnvelope<Void>> missing() {
        return response(ErrorCode.RESOURCE_UNAVAILABLE, 404);
    }

    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    ResponseEntity<ApiEnvelope<Void>> dependency() {
        return response(ErrorCode.DEPENDENCY_UNAVAILABLE, 503);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiEnvelope<Void>> method() {
        return response(ErrorCode.VALIDATION_ERROR, 405);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiEnvelope<Void>> unexpected() {
        return response(ErrorCode.INTERNAL_ERROR, 500);
    }
}
