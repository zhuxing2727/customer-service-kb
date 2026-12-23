package com.zhuxing.cskb.aiclient.infrastructure.http;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.application.gateway.AiGenerationGateway;
import com.zhuxing.cskb.conversation.application.gateway.RetrievalGateway;
import com.zhuxing.cskb.platform.api.ServiceTokens;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** One physical HTTP attempt per call. Closing or timing out a stream closes its response body. */
public final class InternalAiClient
        implements RetrievalGateway, AiGenerationGateway, AutoCloseable {
    private final URI base;
    private final HttpClient http;
    private final ObjectMapper json;
    private final ServiceTokens tokens;
    private final Clock clock;
    private final ScheduledExecutorService timer;
    private final Set<LiveStream> streams = ConcurrentHashMap.newKeySet();
    private final Set<InputStream> responseBodies = ConcurrentHashMap.newKeySet();

    public InternalAiClient(URI base, ObjectMapper json, ServiceTokens tokens, Clock clock) {
        this(base, json, tokens, clock, false);
    }

    public InternalAiClient(
            URI base, ObjectMapper json, ServiceTokens tokens, Clock clock, boolean localHttp) {
        if (base == null
                || base.getHost() == null
                || base.getUserInfo() != null
                || base.getQuery() != null
                || base.getFragment() != null
                || !Set.of("http", "https").contains(base.getScheme())
                || (!localHttp
                        && !"https".equals(base.getScheme())
                        && !Set.of("localhost", "127.0.0.1", "::1").contains(base.getHost())))
            throw new IllegalArgumentException("INVALID_INTERNAL_AI_URI");
        this.base = base;
        this.json = json;
        this.tokens = tokens;
        this.clock = clock;
        this.http =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(3))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
        this.timer =
                Executors.newSingleThreadScheduledExecutor(
                        r -> {
                            var thread = new Thread(r, "conversation-ai-deadlines");
                            thread.setDaemon(true);
                            return thread;
                        });
    }

    private HttpRequest request(
            ExecutionContext context,
            RetrievalGateway.Scope scope,
            String route,
            String permission,
            Object body,
            String accept,
            String callId,
            String profileSignature,
            int maximum,
            ResourceId profileId,
            int profileRevision) {
        if (!scope.tenantId().equals(context.tenant().tenantId())
                || scope.turnId() == null
                || !scope.expiresAt().isAfter(clock.instant()))
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        var claims = new LinkedHashMap<String, Object>();
        claims.put("tenantId", scope.tenantId().value());
        claims.put("turnId", scope.turnId().value());
        claims.put("kbIds", scope.kbIds().stream().map(ResourceId::value).toList());
        claims.put("generation", scope.generation());
        claims.put("authzEpoch", scope.authzEpoch());
        claims.put("scope", List.of(permission));
        claims.put("maxCandidates", 80);
        if (callId != null) claims.put("callId", callId);
        if (profileSignature != null) claims.put("modelProfileSignature", profileSignature);
        claims.put("maxOutputTokens", maximum);
        if (profileId != null) {
            claims.put("modelProfileId", profileId.value());
            claims.put("profileRevision", profileRevision);
        }
        String token = tokens.issue("cskb-ai", "cskb-java", claims, Duration.ofSeconds(60));
        try {
            // Build explicitly: ResourceId is a wire decimal string, independent of caller
            // ObjectMapper settings.
            return HttpRequest.newBuilder(base.resolve(route))
                    .timeout(Duration.ofSeconds(12))
                    .header("Authorization", "Bearer " + token)
                    .header("X-Request-Id", context.request().requestId())
                    .header("traceparent", context.request().traceparent())
                    .header("Content-Type", "application/json")
                    .header("Accept", accept)
                    .POST(
                            HttpRequest.BodyPublishers.ofString(
                                    json.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
        } catch (IOException invalid) {
            throw new IllegalStateException("AI_REQUEST_ENCODING_FAILED", invalid);
        }
    }

    private ObjectNode scope(RetrievalGateway.Scope s) {
        var node = json.createObjectNode();
        node.put("tenantId", s.tenantId().value());
        var kbIds = node.putArray("kbIds");
        s.kbIds().forEach(k -> kbIds.add(k.value()));
        node.put("turnId", s.turnId().value());
        node.put("authzEpoch", s.authzEpoch());
        node.put("generation", s.generation());
        node.put("expiresAt", s.expiresAt().toString());
        return node;
    }

    private HttpResponse<InputStream> send(HttpRequest request, boolean retrieval) {
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                response.body().close();
                throw new BusinessException(
                        retrieval
                                ? ErrorCode.SEARCH_UPSTREAM_ERROR
                                : ErrorCode.MODEL_UPSTREAM_ERROR);
            }
            return response;
        } catch (HttpTimeoutException timeout) {
            throw new BusinessException(
                    retrieval ? ErrorCode.RETRIEVAL_TIMEOUT : ErrorCode.MODEL_TIMEOUT);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        } catch (IOException failure) {
            throw new BusinessException(
                    retrieval ? ErrorCode.SEARCH_UPSTREAM_ERROR : ErrorCode.MODEL_UPSTREAM_ERROR);
        }
    }

    @Override
    public List<RetrievalGateway.Candidate> search(
            ExecutionContext context, RetrievalGateway.Request request) {
        var body = json.createObjectNode();
        body.set("scope", scope(request.scope()));
        body.put("query", request.query());
        var kbs = body.putArray("kbIds");
        request.kbIds().forEach(id -> kbs.add(id.value()));
        body.put("generation", request.generation());
        body.put("embeddingProfileSignature", request.embeddingProfileSignature());
        body.put("topK", request.topK());
        var response =
                send(
                        request(
                                context,
                                request.scope(),
                                "/internal/v1/retrieval/search",
                                "retrieval:search",
                                body,
                                "application/json",
                                null,
                                request.embeddingProfileSignature(),
                                0,
                                null,
                                0),
                        true);
        try {
            byte[] bytes = readBody(response, 262144, true);
            var envelope = json.readTree(bytes);
            if (envelope == null || !"OK".equals(envelope.path("code").asText()))
                throw new BusinessException(ErrorCode.SEARCH_UPSTREAM_ERROR);
            var candidates = envelope.required("data").required("candidates");
            if (!candidates.isArray() || candidates.size() > 80)
                throw new BusinessException(ErrorCode.SEARCH_UPSTREAM_ERROR);
            var result = new ArrayList<RetrievalGateway.Candidate>();
            for (var item : candidates) {
                double score = item.required("fusedScore").doubleValue();
                if (!Double.isFinite(score) || score < 0)
                    throw new BusinessException(ErrorCode.SEARCH_UPSTREAM_ERROR);
                result.add(
                        new RetrievalGateway.Candidate(
                                id(item, "chunkId"),
                                id(item, "manifestId"),
                                id(item, "indexBuildId"),
                                id(item, "versionId"),
                                score));
            }
            return List.copyOf(result);
        } catch (IOException | IllegalArgumentException malformed) {
            throw new BusinessException(ErrorCode.SEARCH_UPSTREAM_ERROR);
        }
    }

    private static ResourceId id(JsonNode node, String field) {
        var value = node.required(field);
        if (!value.isTextual()) throw new IllegalArgumentException("INVALID_AI_ID");
        return new ResourceId(value.textValue());
    }

    private static void requireContentType(HttpResponse<?> response, String expected) {
        if (!response.headers()
                .firstValue("Content-Type")
                .orElse("")
                .toLowerCase(Locale.ROOT)
                .startsWith(expected)) throw new BusinessException(ErrorCode.MODEL_UPSTREAM_ERROR);
    }

    @Override
    public Stream open(
            ExecutionContext context, String callId, AiGenerationGateway.Request request) {
        var body = json.createObjectNode();
        body.set("scope", scope(request.scope()));
        body.put("question", request.question());
        var history = body.putArray("history");
        request.history()
                .forEach(
                        h -> history.addObject().put("role", h.role()).put("content", h.content()));
        var evidence = body.putArray("approvedEvidence");
        request.approvedEvidence()
                .forEach(
                        e -> {
                            var n = evidence.addObject();
                            n.put("evidenceId", e.evidenceId());
                            n.put("chunkId", e.chunkId().value());
                            n.put("content", e.content());
                            n.put("contentHash", e.contentHash());
                            n.put("title", e.title());
                            n.put("versionId", e.versionId().value());
                            n.set("location", json.valueToTree(e.location()));
                        });
        body.put("chatProfileSignature", request.chatProfileSignature());
        body.put("promptVersion", request.promptVersion());
        body.put("maxTokens", request.maxTokens());
        var response =
                send(
                        request(
                                context,
                                request.scope(),
                                "/internal/v1/generation/stream",
                                "generation:stream",
                                body,
                                "text/event-stream",
                                callId,
                                request.chatProfileSignature(),
                                request.maxTokens(),
                                request.modelProfileId(),
                                request.profileRevision()),
                        false);
        try {
            requireContentType(response, "text/event-stream");
        } catch (RuntimeException failure) {
            try {
                response.body().close();
            } catch (IOException ignored) {
            }
            throw failure;
        }
        var stream = new LiveStream(response.body(), callId);
        streams.add(stream);
        return stream;
    }

    @Override
    public void cancel(ExecutionContext context, RetrievalGateway.Scope scope, String reason) {
        var body = json.createObjectNode();
        body.set("scope", scope(scope));
        body.put("reason", reason);
        var response =
                send(
                        request(
                                context,
                                scope,
                                "/internal/v1/turns/" + scope.turnId().value() + "/cancel",
                                "turn:cancel",
                                body,
                                "application/json",
                                null,
                                null,
                                0,
                                null,
                                0),
                        false);
        readBody(response, 16384, false);
    }

    private byte[] readBody(HttpResponse<InputStream> response, int maximum, boolean retrieval) {
        var timedOut = new java.util.concurrent.atomic.AtomicBoolean();
        InputStream stream = response.body();
        responseBodies.add(stream);
        var deadline =
                timer.schedule(
                        () -> {
                            timedOut.set(true);
                            try {
                                stream.close();
                            } catch (IOException ignored) {
                            }
                        },
                        12,
                        TimeUnit.SECONDS);
        try (stream) {
            if (!response.headers()
                    .firstValue("Content-Type")
                    .orElse("")
                    .toLowerCase(Locale.ROOT)
                    .startsWith("application/json"))
                throw new BusinessException(
                        retrieval
                                ? ErrorCode.SEARCH_UPSTREAM_ERROR
                                : ErrorCode.MODEL_UPSTREAM_ERROR);
            byte[] bytes = stream.readNBytes(maximum + 1);
            if (timedOut.get())
                throw new BusinessException(
                        retrieval ? ErrorCode.RETRIEVAL_TIMEOUT : ErrorCode.MODEL_TIMEOUT);
            if (bytes.length > maximum)
                throw new BusinessException(
                        retrieval
                                ? ErrorCode.SEARCH_UPSTREAM_ERROR
                                : ErrorCode.MODEL_UPSTREAM_ERROR);
            return bytes;
        } catch (IOException failed) {
            throw new BusinessException(
                    timedOut.get()
                            ? (retrieval ? ErrorCode.RETRIEVAL_TIMEOUT : ErrorCode.MODEL_TIMEOUT)
                            : (retrieval
                                    ? ErrorCode.SEARCH_UPSTREAM_ERROR
                                    : ErrorCode.MODEL_UPSTREAM_ERROR));
        } finally {
            deadline.cancel(false);
            responseBodies.remove(stream);
        }
    }

    public final class LiveStream implements Stream {
        private final InputStream input;
        private final String callId;
        private final long started = System.nanoTime();
        private volatile long lastRead = started;
        private volatile boolean closed;
        private final ScheduledFuture<?> watchdog;

        private LiveStream(InputStream input, String callId) {
            this.input = input;
            this.callId = callId;
            watchdog =
                    timer.scheduleAtFixedRate(
                            () -> {
                                long time = System.nanoTime();
                                if (time - started > TimeUnit.SECONDS.toNanos(90)
                                        || time - lastRead > TimeUnit.SECONDS.toNanos(15)) close();
                            },
                            1,
                            1,
                            TimeUnit.SECONDS);
        }

        @Override
        public void read(Consumer<Frame> consumer) {
            try (var reader =
                    new InputStreamReader(
                            input,
                            StandardCharsets.UTF_8
                                    .newDecoder()
                                    .onMalformedInput(CodingErrorAction.REPORT)
                                    .onUnmappableCharacter(CodingErrorAction.REPORT))) {
                String event = null;
                var data = new StringBuilder();
                var line = new StringBuilder();
                int ch;
                int events = 0;
                boolean first = true;
                while ((ch = reader.read()) != -1) {
                    lastRead = System.nanoTime();
                    if (first && ch == 0xFEFF) {
                        first = false;
                        continue;
                    }
                    first = false;
                    if (ch == '\r') continue;
                    if (ch != '\n') {
                        line.append((char) ch);
                        if (line.length() > 16384)
                            throw new BusinessException(ErrorCode.MODEL_UPSTREAM_ERROR);
                        continue;
                    }
                    String value = line.toString();
                    line.setLength(0);
                    if (value.isEmpty()) {
                        if (data.length() > 0) {
                            if (++events > 8192 || event == null)
                                throw new BusinessException(ErrorCode.MODEL_UPSTREAM_ERROR);
                            consumer.accept(frame(event, data.toString(), callId));
                            if ("end".equals(event)) return;
                        }
                        data.setLength(0);
                        event = null;
                        continue;
                    }
                    if (value.startsWith(":")) continue;
                    int colon = value.indexOf(':');
                    String field = colon < 0 ? value : value.substring(0, colon);
                    String content = colon < 0 ? "" : value.substring(colon + 1);
                    if (content.startsWith(" ")) content = content.substring(1);
                    if ("event".equals(field)) event = content;
                    else if ("data".equals(field)) {
                        if (!data.isEmpty()) data.append('\n');
                        data.append(content);
                        if (data.length() > 32768)
                            throw new BusinessException(ErrorCode.MODEL_UPSTREAM_ERROR);
                    }
                }
                if (closed || !line.isEmpty() || !data.isEmpty())
                    throw new BusinessException(ErrorCode.MODEL_UPSTREAM_ERROR);
            } catch (IOException malformed) {
                throw new BusinessException(ErrorCode.MODEL_UPSTREAM_ERROR);
            } finally {
                close();
            }
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            watchdog.cancel(false);
            try {
                input.close();
            } catch (IOException ignored) {
            }
            streams.remove(this);
        }
    }

    Frame frame(String event, String payload, String callId) {
        try {
            var data = json.readTree(payload);
            return switch (event) {
                case "delta" -> {
                    var seq = data.required("seq");
                    var text = data.required("text");
                    if (!seq.isIntegralNumber()
                            || !seq.canConvertToInt()
                            || seq.intValue() < 1
                            || !text.isTextual()
                            || text.textValue().isEmpty()
                            || text.textValue().length() > 4096)
                        throw new IllegalArgumentException("INVALID_DELTA");
                    yield new Frame(event, seq.intValue(), text.textValue(), null, null, false);
                }
                case "usage" -> {
                    if (!callId.equals(data.required("callId").textValue()))
                        throw new IllegalArgumentException("INVALID_CALL");
                    String status = data.required("usageStatus").textValue();
                    if (status == null
                            || !Set.of("ACTUAL", "ESTIMATED", "UNKNOWN").contains(status))
                        throw new IllegalArgumentException("INVALID_USAGE");
                    Long in = number(data.required("inputTokens"));
                    Long out = number(data.required("outputTokens"));
                    var provider = data.required("providerRequestId");
                    if ((!provider.isNull()
                                    && (!provider.isTextual()
                                            || provider.textValue().length() > 255))
                            || (!"UNKNOWN".equals(status) && (in == null || out == null)))
                        throw new IllegalArgumentException("INVALID_USAGE");
                    yield new Frame(
                            event,
                            0,
                            null,
                            new Usage(
                                    callId,
                                    in,
                                    out,
                                    status,
                                    provider.isNull() ? null : provider.textValue()),
                            null,
                            false);
                }
                case "end" -> {
                    String reason = data.required("finishReason").textValue();
                    if (reason == null
                            || !Set.of("STOP", "LENGTH", "CANCELLED").contains(reason)
                            || !data.required("usageReported").isBoolean())
                        throw new IllegalArgumentException("INVALID_END");
                    yield new Frame(
                            event,
                            0,
                            null,
                            null,
                            reason,
                            data.required("usageReported").booleanValue());
                }
                default -> throw new BusinessException(ErrorCode.MODEL_UPSTREAM_ERROR);
            };
        } catch (IOException | IllegalArgumentException invalid) {
            throw new BusinessException(ErrorCode.MODEL_UPSTREAM_ERROR);
        }
    }

    private static Long number(JsonNode value) {
        if (value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0)
            throw new IllegalArgumentException("INVALID_USAGE");
        return value.longValue();
    }

    @Override
    public void close() {
        streams.forEach(LiveStream::close);
        responseBodies.forEach(
                body -> {
                    try {
                        body.close();
                    } catch (IOException ignored) {
                    }
                });
        timer.shutdownNow();
        http.close();
    }
}
