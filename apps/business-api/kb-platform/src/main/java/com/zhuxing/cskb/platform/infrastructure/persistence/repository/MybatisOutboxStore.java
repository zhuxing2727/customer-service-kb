package com.zhuxing.cskb.platform.infrastructure.persistence.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.platform.api.OutboxStore;
import com.zhuxing.cskb.platform.infrastructure.messaging.EventEnvelope;
import com.zhuxing.cskb.platform.infrastructure.persistence.mapper.OutboxMapper;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class MybatisOutboxStore implements OutboxStore {
    private final OutboxMapper mapper;
    private final IdGenerator ids;
    private final ObjectMapper json;
    private final Clock clock;

    public MybatisOutboxStore(
            OutboxMapper mapper, IdGenerator ids, ObjectMapper json, Clock clock) {
        this.mapper = mapper;
        this.ids = ids;
        this.json = json;
        this.clock = clock;
    }

    public String append(
            ExecutionContext context,
            String eventType,
            String aggregateType,
            ResourceId aggregateId,
            Map<String, Object> payload) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("OUTBOX_REQUIRES_BUSINESS_TRANSACTION");
        if (context.tenant() == null || !aggregateType.matches("[A-Z_]{1,64}"))
            throw new IllegalArgumentException("INVALID_OUTBOX_SCOPE");
        String eventId = UUID.randomUUID().toString();
        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("eventId", eventId);
        envelope.put("eventType", eventType);
        envelope.put("schemaVersion", 1);
        envelope.put("occurredAt", clock.instant().toString());
        envelope.put("producer", "business-api");
        envelope.put("tenantId", context.tenant().tenantId().value());
        envelope.put("aggregateId", aggregateId.value());
        envelope.put("correlationId", context.request().requestId());
        envelope.put("causationId", null);
        envelope.put("traceparent", context.request().traceparent());
        envelope.put("payload", payload);
        try {
            String encoded = json.writeValueAsString(envelope);
            EventEnvelope.parse(json, encoded);
            mapper.append(
                    ids.next().value(),
                    context.tenant().tenantId().value(),
                    eventId,
                    aggregateType,
                    aggregateId.value(),
                    eventType,
                    encoded,
                    context.request().traceId());
            return eventId;
        } catch (java.io.IOException ex) {
            throw new IllegalArgumentException("INVALID_EVENT", ex);
        }
    }
}
