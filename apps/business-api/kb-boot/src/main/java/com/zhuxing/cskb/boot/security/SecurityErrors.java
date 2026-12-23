package com.zhuxing.cskb.boot.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.logging.SafeEvents;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.UUID;

public final class SecurityErrors {
    private final ObjectMapper json;
    private final Clock clock;

    public SecurityErrors(ObjectMapper json, Clock clock) {
        this.json = json;
        this.clock = clock;
    }

    public void write(HttpServletResponse response, ErrorCode code) throws IOException {
        if (response.isCommitted()) return;
        var context = ExecutionContexts.current();
        String id = context == null ? UUID.randomUUID().toString() : context.request().requestId();
        response.setStatus(code.status());
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");
        SafeEvents.requestFailed(code);
        json.writeValue(response.getOutputStream(), ApiEnvelope.error(code, id, clock));
    }
}
