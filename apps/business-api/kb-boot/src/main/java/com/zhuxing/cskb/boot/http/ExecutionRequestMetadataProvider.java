package com.zhuxing.cskb.boot.http;

import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import org.springframework.stereotype.Component;

@Component
public final class ExecutionRequestMetadataProvider implements RequestMetadataProvider {
    @Override
    public String requestId() {
        var context = ExecutionContexts.current();
        if (context == null) {
            throw new IllegalStateException("REQUEST_CONTEXT_REQUIRED");
        }
        return context.request().requestId();
    }
}
