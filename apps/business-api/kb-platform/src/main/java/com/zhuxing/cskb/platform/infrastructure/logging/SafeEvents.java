package com.zhuxing.cskb.platform.infrastructure.logging;

import com.zhuxing.cskb.common.error.ErrorCode;
import org.slf4j.LoggerFactory;

/** Fixed event catalog and numeric metadata only: no body, URL, headers or exception text. */
public final class SafeEvents {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("cskb.events");

    private SafeEvents() {}

    public static void requestCompleted(int status, long elapsedMillis) {
        LOG.atInfo()
                .addKeyValue("httpStatus", status)
                .addKeyValue("elapsedMs", elapsedMillis)
                .log("request.completed");
    }

    public static void requestFailed(ErrorCode code) {
        LOG.atWarn().addKeyValue("errorCode", code.name()).log("request.failed");
    }
}
