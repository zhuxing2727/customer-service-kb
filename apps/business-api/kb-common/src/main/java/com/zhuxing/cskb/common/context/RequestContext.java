package com.zhuxing.cskb.common.context;

import java.util.Objects;

public record RequestContext(String requestId, String traceId, String spanId, Origin origin) {
    public enum Origin {
        HTTP,
        MESSAGE,
        JOB
    }

    public RequestContext {
        if (requestId == null
                || !requestId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
                || traceId == null
                || !traceId.matches("[0-9a-f]{32}")
                || traceId.equals("0".repeat(32))
                || spanId == null
                || !spanId.matches("[0-9a-f]{16}")
                || spanId.equals("0".repeat(16)))
            throw new IllegalArgumentException("INVALID_CORRELATION_CONTEXT");
        Objects.requireNonNull(origin);
    }

    public String traceparent() {
        return "00-" + traceId + "-" + spanId + "-01";
    }
}
