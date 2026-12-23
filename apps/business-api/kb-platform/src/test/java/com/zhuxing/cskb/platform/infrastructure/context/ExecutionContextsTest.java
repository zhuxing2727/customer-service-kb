package com.zhuxing.cskb.platform.infrastructure.context;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.RequestContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.platform.api.*;
import com.zhuxing.cskb.platform.infrastructure.logging.Correlation;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class ExecutionContextsTest {
    static ExecutionContext context(String tenant, RequestContext.Origin origin) {
        return new ExecutionContext(
                Correlation.create(origin, "fixture-" + tenant, null),
                new TenantContext(new ResourceId(tenant), new ResourceId("11")));
    }

    @AfterEach
    void clear() {
        ExecutionContexts.clear();
    }

    @Test
    void noContextMeansNoTenantAndHeadersAreNotTrusted() {
        assertThrows(IllegalStateException.class, ExecutionContexts::requireTenant);
        try (var scope =
                ExecutionContexts.open(
                        new ExecutionContext(
                                Correlation.create(RequestContext.Origin.HTTP, "request", null),
                                null))) {
            assertThrows(IllegalStateException.class, ExecutionContexts::requireTenant);
        }
    }

    @Test
    void normalAndExceptionalScopesRestoreRequestButNotAnotherTenant() {
        var context = context("1000", RequestContext.Origin.HTTP);
        try (var scope = ExecutionContexts.open(new ExecutionContext(context.request(), null))) {
            try (var tenant = ExecutionContexts.open(context)) {
                assertEquals("1000", ExecutionContexts.requireTenant().tenantId().value());
            }
            assertNull(ExecutionContexts.current().tenant());
        }
        assertNull(ExecutionContexts.current());
        try (var scope = ExecutionContexts.open(context)) {
            assertThrows(
                    IllegalStateException.class,
                    () ->
                            ExecutionContexts.open(
                                    context.withTenant(
                                            new TenantContext(new ResourceId("2000"), null))));
        }
    }

    @Test
    void reusedWorkerClearsTenantAfterFailureAndForUnscopedWork() throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            for (var origin : RequestContext.Origin.values()) {
                Runnable task;
                try (var scope = ExecutionContexts.open(context("1000", origin))) {
                    task =
                            ExecutionContexts.capture(
                                    () -> {
                                        assertEquals(
                                                "1000",
                                                ExecutionContexts.requireTenant()
                                                        .tenantId()
                                                        .value());
                                        throw new IllegalStateException("fixture-failure");
                                    });
                }
                assertThrows(ExecutionException.class, () -> pool.submit(task).get());
                assertNull(pool.submit(ExecutionContexts::current).get());
                try (var scope = ExecutionContexts.open(context("2000", origin))) {
                    pool.submit(
                                    ExecutionContexts.capture(
                                            () ->
                                                    assertEquals(
                                                            "2000",
                                                            ExecutionContexts.requireTenant()
                                                                    .tenantId()
                                                                    .value())))
                            .get();
                }
                pool.submit(
                                ExecutionContexts.capture(
                                        () -> assertNull(ExecutionContexts.current())))
                        .get();
            }
        }
    }

    @Test
    void ordinaryThreadsDoNotInheritContext() throws Exception {
        try (var scope = ExecutionContexts.open(context("1000", RequestContext.Origin.JOB));
                var pool = Executors.newSingleThreadExecutor()) {
            assertNull(pool.submit(ExecutionContexts::current).get());
        }
    }

    @Test
    void invalidCorrelationHeadersAreReplaced() {
        var value =
                Correlation.create(
                        RequestContext.Origin.MESSAGE,
                        "bad\r\nvalue",
                        "00-" + "0".repeat(32) + "-" + "1".repeat(16) + "-01");
        assertFalse(value.requestId().contains("\n"));
        assertNotEquals("0".repeat(32), value.traceId());
    }
}
