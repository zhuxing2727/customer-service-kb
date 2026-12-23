package com.zhuxing.cskb.platform.infrastructure.context;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.TenantContext;
import java.util.Objects;
import java.util.concurrent.Callable;
import org.slf4j.MDC;

/** Transport/SQL bridge only. Domain methods receive TenantContext explicitly. */
public final class ExecutionContexts {
    private static final ThreadLocal<ExecutionContext> CURRENT = new ThreadLocal<>();

    private ExecutionContexts() {}

    public static ExecutionContext current() {
        return CURRENT.get();
    }

    public static TenantContext requireTenant() {
        var context = CURRENT.get();
        if (context == null || context.tenant() == null)
            throw new IllegalStateException("TENANT_CONTEXT_REQUIRED");
        return context.tenant();
    }

    public static Scope open(ExecutionContext context) {
        Objects.requireNonNull(context);
        var previous = CURRENT.get();
        if (previous != null
                && (!previous.request().equals(context.request())
                        || (previous.tenant() != null
                                && !previous.tenant().equals(context.tenant()))))
            throw new IllegalStateException("CONTEXT_REBIND_REJECTED");
        var previousMdc = MDC.getCopyOfContextMap();
        bind(context);
        return new Scope(Thread.currentThread(), context, previous, previousMdc);
    }

    private static void bind(ExecutionContext context) {
        CURRENT.set(context);
        MDC.clear();
        MDC.put("requestId", context.request().requestId());
        MDC.put("traceId", context.request().traceId());
        MDC.put("spanId", context.request().spanId());
        MDC.put("origin", context.request().origin().name());
        if (context.tenant() != null) MDC.put("tenantId", context.tenant().tenantId().value());
    }

    public static void clear() {
        CURRENT.remove();
        MDC.clear();
    }

    public static <T> T callIsolated(ExecutionContext context, Callable<T> work) throws Exception {
        clear();
        try {
            if (context != null) bind(context);
            return work.call();
        } finally {
            clear();
        }
    }

    public static Runnable capture(Runnable work) {
        var captured = current();
        return () -> {
            clear();
            try {
                if (captured != null) bind(captured);
                work.run();
            } finally {
                clear();
            }
        };
    }

    public static final class Scope implements AutoCloseable {
        private final Thread thread;
        private final ExecutionContext bound, previous;
        private final java.util.Map<String, String> previousMdc;
        private boolean closed;

        private Scope(
                Thread thread,
                ExecutionContext bound,
                ExecutionContext previous,
                java.util.Map<String, String> previousMdc) {
            this.thread = thread;
            this.bound = bound;
            this.previous = previous;
            this.previousMdc = previousMdc;
        }

        @Override
        public void close() {
            if (Thread.currentThread() != thread)
                throw new IllegalStateException("CONTEXT_SCOPE_THREAD_MISMATCH");
            if (closed) return;
            closed = true;
            if (CURRENT.get() != bound) {
                clear();
                throw new IllegalStateException("CONTEXT_SCOPE_ORDER_INVALID");
            }
            CURRENT.remove();
            if (previous != null) CURRENT.set(previous);
            MDC.clear();
            if (previousMdc != null) MDC.setContextMap(previousMdc);
        }
    }
}
