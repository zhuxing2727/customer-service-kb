package com.zhuxing.cskb.boot.http;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.RequestContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.validation.InputLimits;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.logging.Correlation;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "ID_NODE=901",
            "ID_NODE_LOCK_DIR=target/test-node-leases/http",
            "PUBLIC_JSON_MAX_BYTES=16384",
            "spring.task.execution.pool.core-size=1",
            "spring.task.execution.pool.max-size=1"
        })
@AutoConfigureMockMvc
@Import(HttpBoundaryTest.FixtureController.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class HttpBoundaryTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Autowired
    @Qualifier("applicationTaskExecutor")
    AsyncTaskExecutor executor;

    @LocalServerPort int port;

    public record Wire(ResourceId id, BigDecimal cost, String question) {
        public Wire {
            Objects.requireNonNull(id);
            Objects.requireNonNull(cost);
            InputLimits.question(question);
        }
    }

    @RestController
    static class FixtureController {
        private final Clock clock;

        FixtureController(Clock clock) {
            this.clock = clock;
        }

        @PostMapping("/__fixture/wire")
        ApiEnvelope<Wire> wire(@RequestBody Wire value) {
            return ApiEnvelope.success(
                    value, ExecutionContexts.current().request().requestId(), clock);
        }

        @GetMapping("/__fixture/error")
        void error() throws java.sql.SQLException {
            throw new java.sql.SQLException("SELECT password FROM users; fixture-secret-token");
        }

        @GetMapping("/__fixture/context")
        Map<String, Object> context() {
            var current = ExecutionContexts.current();
            return Map.of(
                    "hasTenant",
                    current.tenant() != null,
                    "requestId",
                    current.request().requestId(),
                    "traceId",
                    current.request().traceId());
        }
    }

    private void report(String name, String body) throws Exception {
        String path = System.getProperty("cskb.report.dir");
        if (path != null) {
            Path out = Path.of(path, name);
            Files.createDirectories(out.getParent());
            Files.writeString(out, body);
        }
    }

    @Test
    void unsignedIdsMoneyAndUtcRoundTripOnTheWire() throws Exception {
        String body =
                "{\"id\":\"18446744073709551615\",\"cost\":\"0.12345678\",\"question\":\"测试\"}";
        var result =
                mvc.perform(
                                post("/__fixture/wire")
                                        .contentType("application/json")
                                        .header("X-Request-Id", "wire-test")
                                        .content(body))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.id").value("18446744073709551615"))
                        .andExpect(jsonPath("$.data.cost").value("0.12345678"))
                        .andExpect(jsonPath("$.requestId").value("wire-test"))
                        .andReturn();
        String response =
                result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(json.readTree(response).get("timestamp").asText().endsWith("Z"));
        report("wire-response.json", response);
    }

    @Test
    void timestampsAcceptOnlyRfc3339StringsAndNormalizeToUtc() throws Exception {
        assertThrows(Exception.class, () -> json.readValue("123", java.time.Instant.class));
        var instant = json.readValue("\"2026-12-04T08:00:00+08:00\"", java.time.Instant.class);
        assertEquals("\"2026-12-04T00:00:00Z\"", json.writeValueAsString(instant));
    }

    @Test
    void numericOverflowLeadingZeroAndUnknownFieldsAreRejected() throws Exception {
        for (String id :
                List.of("9007199254740993", "1e10", "\"01\"", "\"18446744073709551616\"", "null")) {
            mvc.perform(
                            post("/__fixture/wire")
                                    .contentType("application/json")
                                    .content(
                                            "{\"id\":"
                                                    + id
                                                    + ",\"cost\":\"0.1\",\"question\":\"q\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(
                        post("/__fixture/wire")
                                .contentType("application/json")
                                .content(
                                        "{\"id\":\"1\",\"cost\":\"0.1\",\"question\":\"q\",\"tenantId\":\"2000\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(
                        post("/__fixture/wire")
                                .contentType("application/json")
                                .content("{\"id\":\"1\",\"cost\":0.1,\"question\":\"q\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(
                        post("/__fixture/wire")
                                .contentType("application/json")
                                .content(
                                        "{\"id\":\"1\",\"id\":\"2\",\"cost\":\"0.1\",\"question\":\"q\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unicodeQuestionLimitMatchesContractCodePoints() throws Exception {
        for (int count : List.of(2000, 2001)) {
            String body =
                    json.writeValueAsString(
                            Map.of(
                                    "id",
                                    "9007199254740993",
                                    "cost",
                                    "0.1",
                                    "question",
                                    "😀".repeat(count)));
            mvc.perform(post("/__fixture/wire").contentType("application/json").content(body))
                    .andExpect(status().is(count == 2000 ? 200 : 400));
        }
    }

    @Test
    void sqlSecretsHeadersAndQueryStringsDoNotEnterErrorsOrApplicationLogs() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger("cskb.events");
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            var result =
                    mvc.perform(
                                    get("/__fixture/error?token=query-secret")
                                            .header("Authorization", "Bearer header-secret")
                                            .header("Cookie", "__Host-session=cookie-secret")
                                            .header("X-Request-Id", "error-test"))
                            .andExpect(status().isInternalServerError())
                            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                            .andExpect(jsonPath("$.data").isEmpty())
                            .andExpect(header().string("X-Request-Id", "error-test"))
                            .andReturn();
            String body =
                    result.getResponse()
                            .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            report("error-response.json", body);
            String logs =
                    events.list.stream()
                            .map(
                                    e ->
                                            e.getFormattedMessage()
                                                    + e.getKeyValuePairs()
                                                    + e.getMDCPropertyMap())
                            .reduce("", String::concat);
            for (String secret :
                    List.of(
                            "SELECT",
                            "password",
                            "fixture-secret-token",
                            "header-secret",
                            "cookie-secret",
                            "query-secret")) {
                assertFalse(body.contains(secret));
                assertFalse(logs.contains(secret));
            }
            assertTrue(logs.contains("request.failed"));
            assertTrue(logs.contains("error-test"));
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }

    @Test
    void requestMetadataPropagatesButTenantHeadersNeverCreateAuthority() throws Exception {
        for (String tenant : List.of("1000", "2000")) {
            mvc.perform(
                            get("/__fixture/context")
                                    .header("X-Tenant-Id", tenant)
                                    .header("X-Request-Id", "tenant-" + tenant)
                                    .header(
                                            "traceparent",
                                            "00-" + "1".repeat(32) + "-" + "2".repeat(16) + "-01"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.hasTenant").value(false))
                    .andExpect(jsonPath("$.traceId").value("1".repeat(32)));
            assertNull(ExecutionContexts.current());
            assertNull(org.slf4j.MDC.get("tenantId"));
        }
    }

    @Test
    void actualBootExecutorCapturesAndClearsContextAfterAsyncFailure() throws Exception {
        var context =
                new ExecutionContext(
                        Correlation.create(RequestContext.Origin.MESSAGE, "async-test", null),
                        new TenantContext(new ResourceId("1000"), new ResourceId("1301")));
        try (var scope = ExecutionContexts.open(context)) {
            assertEquals(
                    "1000",
                    executor.submit(() -> ExecutionContexts.requireTenant().tenantId().value())
                            .get());
            assertThrows(
                    ExecutionException.class,
                    () ->
                            executor.submit(
                                            () -> {
                                                throw new IllegalStateException(
                                                        "synthetic-failure");
                                            })
                                    .get());
        }
        assertNull(executor.submit(ExecutionContexts::current).get());
    }

    @Test
    void oversizedKnownLengthAndRealChunkedRequestsReturn413() throws Exception {
        String body = "{\"id\":\"1\",\"cost\":\"0.1\",\"question\":\"" + "q".repeat(20000) + "\"}";
        mvc.perform(post("/__fixture/wire").contentType("application/json").content(body))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("REQUEST_TOO_LARGE"));
        var request =
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/__fixture/wire"))
                        .header("Content-Type", "application/json")
                        .POST(
                                HttpRequest.BodyPublishers.ofInputStream(
                                        () ->
                                                new java.io.ByteArrayInputStream(
                                                        body.getBytes(
                                                                java.nio.charset.StandardCharsets
                                                                        .UTF_8))))
                        .build();
        var response =
                HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(413, response.statusCode());
        assertEquals("REQUEST_TOO_LARGE", json.readTree(response.body()).get("code").asText());
    }
}
