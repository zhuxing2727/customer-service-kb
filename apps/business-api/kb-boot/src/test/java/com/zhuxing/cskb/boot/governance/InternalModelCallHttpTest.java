package com.zhuxing.cskb.boot.governance;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.boot.bootstrap.WireConfiguration;
import com.zhuxing.cskb.boot.http.governance.InternalModelCallController;
import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.governance.api.ModelCallService;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.logging.Correlation;
import com.zhuxing.cskb.platform.infrastructure.security.HmacServiceTokens;
import java.lang.reflect.Proxy;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.converter.json.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Wire compatibility at the controller boundary; the shared security chain has its own tests. */
class InternalModelCallHttpTest {
    private static final String SIGNATURE = "a".repeat(64);
    private static final String CALL = "call.python-0001";
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-07T23:59:00Z"), ZoneOffset.UTC);
    private ObjectMapper json;
    private MockMvc http;
    private InternalModelCallController controller;
    private ModelCallService.Reserve reserved;
    private ModelCallService.Settle settled;
    private String ownerKey;
    private int ownerChecks;
    private ExecutionContexts.Scope context;
    private final List<Map<String, Object>> exchanges = new ArrayList<>();

    @BeforeEach
    void setup() {
        try (var wire = new AnnotationConfigApplicationContext(WireConfiguration.class)) {
            var builder = new Jackson2ObjectMapperBuilder();
            wire.getBean(Jackson2ObjectMapperBuilderCustomizer.class).customize(builder);
            json = builder.build();
        }
        var calls =
                (ModelCallService)
                        Proxy.newProxyInstance(
                                getClass().getClassLoader(),
                                new Class<?>[] {ModelCallService.class},
                                (proxy, method, args) -> {
                                    var tenant = (TenantContext) args[0];
                                    assertEquals(new ResourceId("1000"), tenant.tenantId());
                                    assertNull(tenant.memberId());
                                    return switch (method.getName()) {
                                        case "reserve" -> {
                                            reserved = (ModelCallService.Reserve) args[1];
                                            yield new ModelCallService.Reservation(
                                                    CALL,
                                                    "RESERVED",
                                                    1000,
                                                    clock.instant().plusSeconds(120));
                                        }
                                        case "requireOwner" -> {
                                            assertEquals(CALL, args[1]);
                                            assertEquals(
                                                    "turnId".equals(ownerKey)
                                                            ? new ResourceId("5001")
                                                            : null,
                                                    args[2]);
                                            assertEquals(
                                                    "jobId".equals(ownerKey)
                                                            ? new ResourceId("5001")
                                                            : null,
                                                    args[3]);
                                            ownerChecks++;
                                            yield null;
                                        }
                                        case "dispatch" -> {
                                            assertEquals(
                                                    new ModelCallService.Dispatch(1, SIGNATURE),
                                                    args[2]);
                                            yield new ModelCallService.DispatchResult(
                                                    CALL, true, "IN_FLIGHT");
                                        }
                                        case "settle" -> {
                                            settled = (ModelCallService.Settle) args[2];
                                            yield new ModelCallService.SettleResult(
                                                    CALL,
                                                    "UNKNOWN".equals(settled.usageStatus())
                                                            ? "UNKNOWN"
                                                            : "SETTLED",
                                                    "UNKNOWN".equals(settled.usageStatus())
                                                            ? null
                                                            : "0.00760000",
                                                    "USD");
                                        }
                                        default -> throw new AssertionError(method.getName());
                                    };
                                });
        controller = new InternalModelCallController(calls, () -> "python-request-0001", clock);
        http =
                MockMvcBuilders.standaloneSetup(controller)
                        .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                        .build();
        context =
                ExecutionContexts.open(
                        new ExecutionContext(
                                Correlation.create(
                                        RequestContext.Origin.JOB, "python-request-0001", null),
                                new TenantContext(new ResourceId("1000"), null)));
    }

    private void authenticate(String owner, String scope, String tenant) {
        ownerKey = owner;
        // This is the same signed claim shape produced by Python TokenSigner.
        var tokens = new HmacServiceTokens("synthetic-governance-test-secret-32bytes", clock, json);
        var token =
                tokens.issue(
                        "cskb-java",
                        "cskb-worker",
                        Map.of("tenantId", tenant, "scope", List.of(scope), owner, "5001"),
                        Duration.ofSeconds(60));
        var claims = tokens.verify(token, "cskb-java");
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(claims, null, List.of()));
    }

    @AfterEach
    void cleanup() throws Exception {
        SecurityContextHolder.clearContext();
        context.close();
        var evidence = System.getProperty("cskb.governance.wireEvidence");
        if (evidence != null && !exchanges.isEmpty()) {
            var directory = java.nio.file.Path.of(evidence);
            java.nio.file.Files.createDirectories(directory);
            json.writeValue(directory.resolve(ownerKey + ".json").toFile(), exchanges);
        }
    }

    private String reserveBody(String owner) {
        return """
               {"callId":"call.python-0001","%s":"5001","purpose":"CHAT",
                "modelProfileId":"3001","profileRevision":1,"modelSignature":"%s",
                "estimatedInputTokens":3000,"maxOutputTokens":1000}
               """
                .formatted(owner, SIGNATURE);
    }

    private com.fasterxml.jackson.databind.JsonNode postJson(String suffix, String body)
            throws Exception {
        var response =
                http.perform(
                                post("/internal/v1/model-calls" + suffix)
                                        .contentType("application/json")
                                        .content(body))
                        .andReturn()
                        .getResponse();
        assertEquals(200, response.getStatus(), response.getContentAsString());
        var envelope = json.readTree(response.getContentAsString());
        assertEquals("OK", envelope.path("code").asText());
        assertEquals("python-request-0001", envelope.path("requestId").asText());
        assertTrue(envelope.path("timestamp").isTextual());
        exchanges.add(
                Map.of(
                        "path",
                        "/internal/v1/model-calls" + suffix,
                        "request",
                        json.readTree(body),
                        "response",
                        envelope));
        return envelope.path("data");
    }

    @Test
    void workerJobReserveDispatchAndUnknownSettleMatchPythonWire() throws Exception {
        authenticate("jobId", "model:call", "1000");
        var reservation = postJson("/reservations", reserveBody("jobId"));
        assertEquals("RESERVED", reservation.path("reservationState").asText());
        assertEquals("2026-12-08T00:01:00Z", reservation.path("expiresAt").asText());
        assertEquals(new ResourceId("5001"), reserved.jobId());
        assertNull(reserved.turnId());
        var dispatch =
                postJson(
                        "/" + CALL + "/dispatch",
                        "{\"profileRevision\":1,\"modelSignature\":\"" + SIGNATURE + "\"}");
        assertTrue(dispatch.path("dispatchAllowed").asBoolean());
        var result =
                postJson(
                        "/" + CALL + "/settle",
                        """
{"usageHash":"%s","providerRequestId":null,"usageStatus":"UNKNOWN",
 "inputTokens":null,"outputTokens":null,"profileRevision":1,"modelSignature":"%s"}
"""
                                .formatted("b".repeat(64), SIGNATURE));
        assertEquals("UNKNOWN", result.path("reservationState").asText());
        assertTrue(result.has("cost"));
        assertTrue(result.path("cost").isNull());
        assertNull(settled.inputTokens());
        assertNull(settled.outputTokens());
        assertEquals(2, ownerChecks);
    }

    @Test
    void workerTurnActualSettlementPreservesStringMoneyAndProfileSignature() throws Exception {
        authenticate("turnId", "model:call", "1000");
        postJson("/reservations", reserveBody("turnId"));
        assertEquals(new ResourceId("5001"), reserved.turnId());
        assertNull(reserved.jobId());
        var result =
                postJson(
                        "/" + CALL + "/settle",
                        """
{"usageHash":"%s","providerRequestId":"provider-1","usageStatus":"ACTUAL",
 "inputTokens":3000,"outputTokens":200,"profileRevision":1,"modelSignature":"%s"}
"""
                                .formatted("c".repeat(64), SIGNATURE));
        assertEquals("0.00760000", result.path("cost").textValue());
        assertEquals("USD", result.path("currency").asText());
        assertEquals(SIGNATURE, settled.modelSignature());
        assertEquals(1, settled.profileRevision());
        assertEquals(3000L, settled.inputTokens());
    }

    @Test
    void signedScopeTenantAndOwnerMismatchRejectBeforeReserve() {
        var request =
                new ModelCallService.Reserve(
                        CALL,
                        null,
                        new ResourceId("5001"),
                        "CHAT",
                        new ResourceId("3001"),
                        1,
                        SIGNATURE,
                        3000,
                        1000);
        authenticate("jobId", "ingest:control", "1000");
        assertThrows(BusinessException.class, () -> controller.reserve(request));
        authenticate("jobId", "model:call", "2000");
        assertThrows(BusinessException.class, () -> controller.reserve(request));
        authenticate("turnId", "model:call", "1000");
        assertThrows(BusinessException.class, () -> controller.reserve(request));
        assertNull(reserved);
    }

    @Test
    void numericIdsAndUnknownFieldsFailFrozenWireValidation() throws Exception {
        authenticate("jobId", "model:call", "1000");
        for (var body :
                List.of(
                        reserveBody("jobId").replace("\"3001\"", "3001"),
                        reserveBody("jobId")
                                .replace(
                                        "\"purpose\":",
                                        "\"secretRef\":\"unexpected\",\"purpose\":"))) {
            var response =
                    http.perform(
                                    post("/internal/v1/model-calls/reservations")
                                            .contentType("application/json")
                                            .content(body))
                            .andReturn()
                            .getResponse();
            assertEquals(400, response.getStatus());
        }
        assertNull(reserved);
    }
}
