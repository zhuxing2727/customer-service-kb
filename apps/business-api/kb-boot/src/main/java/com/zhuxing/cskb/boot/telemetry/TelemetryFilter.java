package com.zhuxing.cskb.boot.telemetry;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.web.filter.OncePerRequestFilter;

/** Counts ordinary API responses once without buffering or reading request/response content. */
public final class TelemetryFilter extends OncePerRequestFilter {
    public static final String CODE_ATTRIBUTE = TelemetryFilter.class.getName() + ".errorCode";
    private final AdmissionTelemetry telemetry;

    public TelemetryFilter(AdmissionTelemetry telemetry) {
        this.telemetry = telemetry;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith("/api/v1/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long started = System.nanoTime();
        var recorded = new AtomicBoolean();
        var failure = new AtomicBoolean();
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean turnAdmission =
                "POST".equals(request.getMethod())
                        && path.matches("/api/v1/chat/sessions/[^/]+/turns/?");
        Runnable complete =
                () -> {
                    if (recorded.compareAndSet(false, true)) {
                        Object code = request.getAttribute(CODE_ATTRIBUTE);
                        telemetry.record(
                                response.getStatus(),
                                code instanceof String text ? text : null,
                                failure.get(),
                                System.nanoTime() - started,
                                !turnAdmission);
                    }
                };
        try {
            chain.doFilter(request, response);
        } catch (ServletException | IOException | RuntimeException error) {
            failure.set(true);
            throw error;
        } finally {
            if (request.isAsyncStarted() && !turnAdmission) {
                try {
                    request.getAsyncContext()
                            .addListener(
                                    new AsyncListener() {
                                        public void onComplete(AsyncEvent event) {
                                            complete.run();
                                        }

                                        public void onTimeout(AsyncEvent event) {
                                            failure.set(true);
                                            complete.run();
                                        }

                                        public void onError(AsyncEvent event) {
                                            failure.set(true);
                                            complete.run();
                                        }

                                        public void onStartAsync(AsyncEvent event) {
                                            event.getAsyncContext().addListener(this);
                                        }
                                    });
                } catch (IllegalStateException alreadyCompleted) {
                    complete.run();
                }
            } else {
                complete.run();
            }
        }
    }
}
