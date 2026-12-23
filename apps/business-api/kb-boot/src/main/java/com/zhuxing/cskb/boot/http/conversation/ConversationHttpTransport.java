package com.zhuxing.cskb.boot.http.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.boot.security.TenantAccess;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.*;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/** Bounded HTTP streaming transport and request-context propagation. */
@Component
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
public final class ConversationHttpTransport {
    private static final org.slf4j.Logger LOG =
            LoggerFactory.getLogger(ConversationHttpTransport.class);
    private final ConversationApi api;
    private final ObjectMapper json;
    private final Semaphore writers = new Semaphore(20);
    private final ThreadPoolExecutor generators =
            new ThreadPoolExecutor(
                    0,
                    20,
                    30,
                    TimeUnit.SECONDS,
                    new SynchronousQueue<>(),
                    Thread.ofPlatform().name("conversation-generate-", 0).factory(),
                    new ThreadPoolExecutor.AbortPolicy());

    public ConversationHttpTransport(ConversationApi api, ObjectMapper json) {
        this.api = api;
        this.json = json;
    }

    public ExecutionContext context() {
        var c = ExecutionContexts.current();
        if (c == null) throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        return c.withTenant(TenantAccess.current());
    }

    public StreamingResponseBody start(
            ExecutionContext context,
            ResourceId sessionId,
            String key,
            ConversationApi.CreateTurn command,
            Function<ConversationApi.Turn, ?> replay,
            HttpServletResponse response) {
        if (!writers.tryAcquire()) throw new BusinessException(ErrorCode.SERVICE_BUSY);
        ConversationApi.Started started;
        try {
            started = api.start(context, sessionId, key, command);
        } catch (RuntimeException failure) {
            writers.release();
            throw failure;
        }
        if (started.replay()) {
            writers.release();
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentType("application/json");
            response.setHeader("Cache-Control", "no-store");
            return output -> json.writeValue(output, replay.apply(started.turn()));
        }
        StreamingResponseBody body =
                output -> {
                    var queue = new ArrayBlockingQueue<ConversationApi.Event>(32);
                    var finished = new AtomicBoolean();
                    var closed = new AtomicBoolean();
                    Future<?> worker = null;
                    try (var scope = ExecutionContexts.open(context)) {
                        worker =
                                generators.submit(
                                        () -> {
                                            try {
                                                ExecutionContexts.callIsolated(
                                                        context,
                                                        () -> {
                                                            api.generate(
                                                                    context,
                                                                    started.turn().turnId(),
                                                                    event -> {
                                                                        if (closed.get())
                                                                            throw new StreamClosedException();
                                                                        try {
                                                                            if (!queue.offer(
                                                                                    event,
                                                                                    250,
                                                                                    TimeUnit
                                                                                            .MILLISECONDS))
                                                                                throw new StreamClosedException();
                                                                        } catch (
                                                                                InterruptedException
                                                                                        stopped) {
                                                                            Thread.currentThread()
                                                                                    .interrupt();
                                                                            throw new StreamClosedException();
                                                                        }
                                                                    });
                                                            return null;
                                                        });
                                            } catch (Exception failure) {
                                                // Never manufacture a done event. Status and
                                                // watchdog remain authoritative.
                                            } finally {
                                                finished.set(true);
                                            }
                                        });
                        long sequence = 0;
                        while (!closed.get()) {
                            ConversationApi.Event event;
                            try {
                                event = queue.poll(15, TimeUnit.SECONDS);
                            } catch (InterruptedException stopped) {
                                Thread.currentThread().interrupt();
                                throw new StreamClosedException();
                            }
                            if (event == null) {
                                if (finished.get()) break;
                                output.write(": heartbeat\n\n".getBytes(StandardCharsets.UTF_8));
                                output.flush();
                                continue;
                            }
                            if (java.util.Set.of("answer_delta", "citation", "done")
                                    .contains(event.event()))
                                api.assertStreamOutputAllowed(context, started.turn().turnId());
                            String data = json.writeValueAsString(event.data());
                            String frame =
                                    "id: "
                                            + started.turn().turnId()
                                            + ":"
                                            + (++sequence)
                                            + "\nevent: "
                                            + event.event()
                                            + "\ndata: "
                                            + data
                                            + "\n\n";
                            output.write(frame.getBytes(StandardCharsets.UTF_8));
                            output.flush();
                            if ("done".equals(event.event()) || "error".equals(event.event()))
                                break;
                        }
                    } catch (IOException | RuntimeException failure) {
                        closed.set(true);
                        LOG.atInfo()
                                .addKeyValue("failureType", failure.getClass().getSimpleName())
                                .log("conversation.stream.transport_terminated");
                        boolean interrupted = Thread.interrupted();
                        try {
                            api.cancel(context, started.turn().turnId());
                            LOG.atInfo().log("conversation.stream.disconnect_cancel_completed");
                        } catch (Exception cancelFailure) {
                            Throwable cause = rootCause(cancelFailure);
                            var log =
                                    LOG.atWarn()
                                            .addKeyValue(
                                                    "failureType",
                                                    cancelFailure.getClass().getSimpleName())
                                            .addKeyValue(
                                                    "rootCauseType",
                                                    cause.getClass().getSimpleName());
                            if (cause.getMessage() != null
                                    && cause.getMessage().matches("[A-Z0-9_]{1,80}")) {
                                log.addKeyValue("rootCauseCode", cause.getMessage());
                            }
                            if (cause instanceof SQLException sqlFailure) {
                                log.addKeyValue("sqlState", sqlFailure.getSQLState())
                                        .addKeyValue("vendorCode", sqlFailure.getErrorCode());
                            }
                            log.log("conversation.stream.disconnect_cancel_failed");
                        } finally {
                            if (worker != null) worker.cancel(true);
                            if (interrupted) Thread.currentThread().interrupt();
                        }
                        if (failure instanceof IOException io) throw io;
                    } finally {
                        closed.set(true);
                        if (worker != null && !finished.get()) worker.cancel(true);
                        writers.release();
                    }
                };
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("text/event-stream;charset=UTF-8");
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        return body;
    }

    @PreDestroy
    public void close() {
        generators.shutdownNow();
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        return cause;
    }
}
