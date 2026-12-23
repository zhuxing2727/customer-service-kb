package com.zhuxing.cskb.boot.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.boot.bootstrap.RuntimeSettings;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.RequestContext;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.logging.Correlation;
import com.zhuxing.cskb.platform.infrastructure.logging.SafeEvents;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Clock;
import java.util.Collections;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component("cskbRequestContextFilter")
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public final class RequestContextFilter extends OncePerRequestFilter {
    private static final String ATTRIBUTE = RequestContextFilter.class.getName() + ".context";
    private final RuntimeSettings settings;
    private final ObjectMapper json;
    private final Clock clock;

    public RequestContextFilter(RuntimeSettings settings, ObjectMapper json, Clock clock) {
        this.settings = settings;
        this.json = json;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    private String single(HttpServletRequest request, String name) {
        var values = Collections.list(request.getHeaders(name));
        return values.size() == 1 ? values.get(0) : null;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        RequestContext context = (RequestContext) request.getAttribute(ATTRIBUTE);
        if (context == null) {
            context =
                    Correlation.create(
                            RequestContext.Origin.HTTP,
                            single(request, "X-Request-Id"),
                            single(request, "traceparent"));
            request.setAttribute(ATTRIBUTE, context);
        }
        response.setHeader("X-Request-Id", context.requestId());
        response.setHeader("traceparent", context.traceparent());
        response.setHeader("Cache-Control", "no-store");
        int limit =
                request.getRequestURI().startsWith("/internal/")
                        ? settings.internalBodyLimit()
                        : settings.publicBodyLimit();
        long started = System.nanoTime();
        ExecutionContexts.clear();
        try (var scope = ExecutionContexts.open(new ExecutionContext(context, null))) {
            try {
                if (request.getContentLengthLong() > limit) throw new BodyLimitExceeded();
                chain.doFilter(new BoundedRequest(request, limit), response);
            } catch (BodyLimitExceeded error) {
                if (response.isCommitted()) throw error;
                SafeEvents.requestFailed(ErrorCode.REQUEST_TOO_LARGE);
                response.setStatus(413);
                response.setContentType("application/json");
                response.setCharacterEncoding("UTF-8");
                json.writeValue(
                        response.getOutputStream(),
                        ApiEnvelope.error(ErrorCode.REQUEST_TOO_LARGE, context.requestId(), clock));
            } finally {
                SafeEvents.requestCompleted(
                        response.getStatus(), (System.nanoTime() - started) / 1_000_000);
            }
        } finally {
            ExecutionContexts.clear();
        }
    }
}
