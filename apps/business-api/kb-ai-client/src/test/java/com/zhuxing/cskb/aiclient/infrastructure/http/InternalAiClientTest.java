package com.zhuxing.cskb.aiclient.infrastructure.http;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.application.gateway.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;

class InternalAiClientTest {
    @Test
    void containerHttpRequiresExplicitLocalOptIn() {
        var address = URI.create("http://ai-api:8001");
        assertThrows(
                IllegalArgumentException.class,
                () -> new InternalAiClient(address, json, null, Clock.systemUTC()));
        try (var allowed = new InternalAiClient(address, json, null, Clock.systemUTC(), true)) {
            assertNotNull(allowed);
        }
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new InternalAiClient(
                                URI.create("http://user:password@ai-api:8001"),
                                json,
                                null,
                                Clock.systemUTC(),
                                true));
    }

    private HttpServer server;
    private InternalAiClient client;
    private final ObjectMapper json = new ObjectMapper();
    private final Instant now = Instant.parse("2026-12-07T12:00:00Z");
    private final ExecutionContext context =
            new ExecutionContext(
                    new RequestContext(
                            "ai-client-test",
                            "1".repeat(32),
                            "2".repeat(16),
                            RequestContext.Origin.JOB),
                    new TenantContext(new ResourceId("1"), new ResourceId("2")));
    private final RetrievalGateway.Scope scope =
            new RetrievalGateway.Scope(
                    new ResourceId("1"),
                    List.of(new ResourceId("3")),
                    new ResourceId("4"),
                    1,
                    "g1",
                    now.plusSeconds(60));
    private final AtomicReference<Map<String, Object>> claims = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        client =
                new InternalAiClient(
                        URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                        json,
                        new com.zhuxing.cskb.platform.api.ServiceTokens() {
                            public String issue(
                                    String audience,
                                    String subject,
                                    Map<String, Object> values,
                                    Duration ttl) {
                                assertEquals("cskb-ai", audience);
                                assertEquals("cskb-java", subject);
                                assertEquals(Duration.ofSeconds(60), ttl);
                                claims.set(Map.copyOf(values));
                                return "signed-test-token";
                            }

                            public Map<String, Object> verify(String token, String audience) {
                                throw new AssertionError();
                            }
                        },
                        Clock.fixed(now, ZoneOffset.UTC));
    }

    private void respond(String route, String type, String body) {
        server.createContext(
                route,
                exchange -> {
                    assertEquals(
                            "Bearer signed-test-token",
                            exchange.getRequestHeaders().getFirst("Authorization"));
                    requestBody.set(
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    StandardCharsets.UTF_8));
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", type);
                    exchange.sendResponseHeaders(200, bytes.length);
                    try (var output = exchange.getResponseBody()) {
                        output.write(bytes);
                    }
                });
    }

    private AiGenerationGateway.Request generate() {
        return new AiGenerationGateway.Request(
                scope,
                "question",
                List.of(),
                List.of(),
                "a".repeat(64),
                "rag-v1",
                100,
                new ResourceId("5"),
                2);
    }

    @Test
    void retrievalUsesSignedScopeAndReturnsOnlyIdentifiersAndScores() throws Exception {
        respond(
                "/internal/v1/retrieval/search",
                "application/json",
                "{\"code\":\"OK\",\"data\":{\"candidates\":[{\"chunkId\":\"10\",\"manifestId\":\"11\",\"indexBuildId\":\"12\",\"versionId\":\"13\",\"fusedScore\":0.4}]}}");
        var result =
                client.search(
                        context,
                        new RetrievalGateway.Request(
                                scope, "query", scope.kbIds(), "g1", "b".repeat(64), 40));
        assertEquals(new ResourceId("10"), result.getFirst().chunkId());
        assertEquals(List.of("retrieval:search"), claims.get().get("scope"));
        var body = json.readTree(requestBody.get());
        assertTrue(body.path("scope").path("tenantId").isTextual());
        assertEquals("g1", body.path("generation").asText());
    }

    @Test
    void multilineSseUsageAndEndAreDecodedAndTransportFieldsStayOutsideBody() throws Exception {
        respond(
                "/internal/v1/generation/stream",
                "text/event-stream",
                ": comment\n\n"
                    + "event: delta\n"
                    + "data: {\"seq\":1,\n"
                    + "data: \"text\":\"事实 [1]\"}\n\n"
                    + "event: usage\n"
                    + "data:"
                    + " {\"callId\":\"call-12345\",\"usageStatus\":\"ACTUAL\",\"inputTokens\":5,\"outputTokens\":3,\"providerRequestId\":null}\n\n"
                    + "event: end\n"
                    + "data: {\"finishReason\":\"STOP\",\"usageReported\":true}\n\n");
        var frames = new ArrayList<AiGenerationGateway.Frame>();
        try (var stream = client.open(context, "call-12345", generate())) {
            stream.read(frames::add);
        }
        assertEquals(
                List.of("delta", "usage", "end"),
                frames.stream().map(AiGenerationGateway.Frame::event).toList());
        assertEquals("事实 [1]", frames.getFirst().text());
        assertEquals("5", claims.get().get("modelProfileId"));
        assertEquals(2, claims.get().get("profileRevision"));
        assertFalse(json.readTree(requestBody.get()).has("modelProfileId"));
    }

    @Test
    void mismatchedUsageCallIdFailsClosed() {
        respond(
                "/internal/v1/generation/stream",
                "text/event-stream",
                "event: usage\n"
                    + "data:"
                    + " {\"callId\":\"wrong-call\",\"usageStatus\":\"UNKNOWN\",\"inputTokens\":null,\"outputTokens\":null,\"providerRequestId\":null}\n\n");
        try (var stream = client.open(context, "call-12345", generate())) {
            assertThrows(
                    BusinessException.class,
                    () -> stream.read(frame -> fail("mismatched usage escaped")));
        }
    }

    @Test
    void oversizedRetrievalBodyIsRejected() {
        respond("/internal/v1/retrieval/search", "application/json", " ".repeat(262145));
        var failure =
                assertThrows(
                        BusinessException.class,
                        () ->
                                client.search(
                                        context,
                                        new RetrievalGateway.Request(
                                                scope,
                                                "query",
                                                scope.kbIds(),
                                                "g1",
                                                "b".repeat(64),
                                                40)));
        assertEquals(ErrorCode.SEARCH_UPSTREAM_ERROR, failure.code());
    }

    @Test
    void cancelActuallyCallsScopedEndpoint() {
        respond("/internal/v1/turns/4/cancel", "application/json", "{\"code\":\"OK\"}");
        client.cancel(context, scope, "USER_CANCELLED");
        assertEquals(List.of("turn:cancel"), claims.get().get("scope"));
        assertTrue(requestBody.get().contains("USER_CANCELLED"));
    }

    @AfterEach
    void close() {
        client.close();
        server.stop(0);
    }
}
