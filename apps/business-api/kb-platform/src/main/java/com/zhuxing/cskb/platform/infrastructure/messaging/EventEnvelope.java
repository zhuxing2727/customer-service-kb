package com.zhuxing.cskb.platform.infrastructure.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.id.ResourceId;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

public final class EventEnvelope {
    public static final Set<String> TYPES =
            Set.of(
                    "document.ingest.v1",
                    "document.ingest.completed.v1",
                    "document.ingest.failed.v1",
                    "document.cleanup.v1",
                    "document.cleanup.completed.v1",
                    "document.cleanup.failed.v1");

    private EventEnvelope() {}

    public static JsonNode parse(ObjectMapper json, String value) {
        try {
            if (value == null || value.getBytes(StandardCharsets.UTF_8).length > 262144)
                throw new IllegalArgumentException("EVENT_SIZE_LIMIT");
            var envelope = json.readTree(value);
            UUID.fromString(envelope.path("eventId").asText());
            new ResourceId(envelope.path("tenantId").asText());
            new ResourceId(envelope.path("aggregateId").asText());
            java.time.Instant.parse(envelope.path("occurredAt").asText());
            if (envelope.path("schemaVersion").asInt() != 1
                    || !TYPES.contains(envelope.path("eventType").asText())
                    || !envelope.path("payload").isObject()
                    || !envelope.path("traceparent")
                            .asText()
                            .matches("00-[a-f0-9]{32}-[a-f0-9]{16}-[a-f0-9]{2}")
                    || envelope.path("producer").asText().isBlank()
                    || envelope.path("correlationId").asText().isBlank())
                throw new IllegalArgumentException("INVALID_EVENT_ENVELOPE");
            return envelope;
        } catch (java.io.IOException ex) {
            throw new IllegalArgumentException("INVALID_EVENT_JSON", ex);
        }
    }
}
