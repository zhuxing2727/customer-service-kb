package com.zhuxing.cskb.boot.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.*;
import com.zhuxing.cskb.common.context.RequestContext;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.IngestionResultHandler;
import com.zhuxing.cskb.platform.api.InboxStore;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.messaging.EventEnvelope;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Manual ACK follows the Inbox/domain commit. Quorum redeliveries have a finite retry bound. */
@Component
@ConditionalOnProperty(name = "CSKB_BACKEND_ENABLED", havingValue = "true")
public final class RabbitResultPump implements AutoCloseable {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("cskb.messaging");
    private final ConnectionFactory factory;
    private final ObjectMapper json;
    private final InboxStore inbox;
    private final IngestionResultHandler ingestion;
    private final Clock clock;
    private Connection connection;
    private Channel channel;
    private Instant retryAfter = Instant.EPOCH;

    public RabbitResultPump(
            ConnectionFactory backendRabbitConnectionFactory,
            ObjectMapper json,
            InboxStore inbox,
            IngestionResultHandler ingestion,
            Clock clock) {
        this.factory = backendRabbitConnectionFactory;
        this.json = json;
        this.inbox = inbox;
        this.ingestion = ingestion;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 500, initialDelay = 3000)
    public synchronized void tick() {
        if (clock.instant().isBefore(retryAfter)) return;
        try {
            if (connection == null || !connection.isOpen()) {
                connection = factory.newConnection("cskb-java-results");
                channel = null;
            }
            if (channel == null || !channel.isOpen()) {
                channel = connection.createChannel();
                channel.basicQos(1);
            }
            for (String queue : List.of("kb.ingest-result.q", "kb.cleanup-result.q")) {
                var delivery = channel.basicGet(queue, false);
                if (delivery == null) continue;
                handle(delivery);
            }
        } catch (Exception error) {
            retryAfter = clock.instant().plusSeconds(10);
            LOG.atWarn().log("result.transport_failed");
            closeChannel();
        }
    }

    private void handle(GetResponse delivery) throws java.io.IOException {
        long tag = delivery.getEnvelope().getDeliveryTag();
        try {
            byte[] bytes = delivery.getBody();
            if (bytes.length > 262144) throw new IllegalArgumentException("EVENT_SIZE_LIMIT");
            String value = new String(bytes, StandardCharsets.UTF_8);
            var envelope = EventEnvelope.parse(json, value);
            String type = envelope.path("eventType").asText();
            if (!List.of("document.ingest.completed.v1", "document.ingest.failed.v1")
                    .contains(type)) throw new IllegalArgumentException("UNEXPECTED_RESULT_TYPE");
            String parent = envelope.path("traceparent").asText();
            String span = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            var context =
                    new com.zhuxing.cskb.common.context.ExecutionContext(
                            new RequestContext(
                                    envelope.path("eventId").asText(),
                                    parent.substring(3, 35),
                                    span,
                                    RequestContext.Origin.MESSAGE),
                            new com.zhuxing.cskb.common.context.TenantContext(
                                    new ResourceId(envelope.path("tenantId").asText()), null));
            try (var ignored = ExecutionContexts.open(context)) {
                inbox.consume(
                        context,
                        "java-ingestion-result",
                        value,
                        () -> ingestion.acceptResult(context, value));
            }
            channel.basicAck(tag, false);
        } catch (IllegalArgumentException error) {
            channel.basicReject(tag, false);
            LOG.atWarn().log("result.invalid_dead_lettered");
        } catch (RuntimeException error) {
            boolean invalid =
                    error instanceof BusinessException business
                            && List.of(
                                            ErrorCode.EVIDENCE_INVALID,
                                            ErrorCode.VALIDATION_ERROR,
                                            ErrorCode.RESOURCE_UNAVAILABLE)
                                    .contains(business.code());
            var headers = delivery.getProps().getHeaders();
            Object value = headers == null ? null : headers.get("x-delivery-count");
            long attempts = value instanceof Number number ? number.longValue() : 0;
            boolean requeue = !invalid && attempts < 4;
            channel.basicNack(tag, false, requeue);
            if (requeue) retryAfter = clock.instant().plusSeconds(30);
            LOG.atWarn().addKeyValue("requeued", requeue).log("result.processing_failed");
        }
    }

    private void closeChannel() {
        if (channel != null)
            try {
                channel.close();
            } catch (Exception ignored) {
            }
        channel = null;
    }

    @PreDestroy
    public synchronized void close() {
        closeChannel();
        if (connection != null)
            try {
                connection.close();
            } catch (Exception ignored) {
            }
        connection = null;
    }
}
