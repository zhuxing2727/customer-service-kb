package com.zhuxing.cskb.platform.infrastructure.persistence.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.platform.api.InboxStore;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.idempotency.CanonicalRequest;
import com.zhuxing.cskb.platform.infrastructure.messaging.EventEnvelope;
import com.zhuxing.cskb.platform.infrastructure.persistence.mapper.InboxMapper;
import java.util.Objects;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class MybatisInboxStore implements InboxStore {
    private final InboxMapper mapper;
    private final IdGenerator ids;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    public MybatisInboxStore(
            InboxMapper mapper,
            IdGenerator ids,
            ObjectMapper json,
            PlatformTransactionManager manager) {
        this.mapper = mapper;
        this.ids = ids;
        this.json = json;
        this.tx = new TransactionTemplate(manager);
    }

    public boolean consume(
            ExecutionContext context, String consumer, String encoded, Runnable work) {
        var envelope = EventEnvelope.parse(json, encoded);
        if (context.tenant() == null
                || !consumer.matches("[A-Za-z0-9._-]{1,128}")
                || !context.tenant().tenantId().value().equals(envelope.path("tenantId").asText()))
            throw new IllegalArgumentException("INBOX_SCOPE_MISMATCH");
        String tenant = context.tenant().tenantId().value();
        String event = envelope.path("eventId").asText();
        String hash = new CanonicalRequest(json).hash(envelope);
        try (var ignored = ExecutionContexts.open(context)) {
            try {
                return Boolean.TRUE.equals(
                        tx.execute(
                                status -> {
                                    if (alreadyProcessed(tenant, consumer, event, hash))
                                        return false;
                                    mapper.begin(
                                            ids.next().value(),
                                            tenant,
                                            consumer,
                                            event,
                                            envelope.path("eventType").asText(),
                                            hash);
                                    work.run();
                                    if (mapper.complete(tenant, consumer, event) != 1)
                                        throw new IllegalStateException("INBOX_COMPLETION_LOST");
                                    return true;
                                }));
            } catch (DuplicateKeyException race) {
                tx.executeWithoutResult(
                        status -> {
                            if (!alreadyProcessed(tenant, consumer, event, hash)) throw race;
                        });
                return false;
            }
        }
    }

    private boolean alreadyProcessed(String tenant, String consumer, String event, String hash) {
        var prior = mapper.find(tenant, consumer, event);
        if (prior == null) return false;
        if (!Objects.equals(prior.payloadHash(), hash))
            throw new IllegalArgumentException("EVENT_ID_PAYLOAD_MISMATCH");
        if (!prior.processingStatus().equals("SUCCEEDED"))
            throw new IllegalStateException("INBOX_DELIVERY_NOT_COMMITTED");
        return true;
    }
}
