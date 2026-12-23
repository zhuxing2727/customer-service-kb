package com.zhuxing.cskb.platform.infrastructure.messaging;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** A successful publish means both broker confirm and no mandatory return were observed. */
public final class RabbitPublisher implements AutoCloseable {
    private final ConnectionFactory factory;
    private Connection connection;

    public RabbitPublisher(ConnectionFactory factory) {
        this.factory = factory;
        factory.setConnectionTimeout(2000);
        factory.setHandshakeTimeout(3000);
        factory.setRequestedHeartbeat(15);
        factory.setAutomaticRecoveryEnabled(true);
        factory.setTopologyRecoveryEnabled(true);
    }

    public synchronized void publish(String eventId, String type, String encoded) throws Exception {
        if (!EventEnvelope.TYPES.contains(type))
            throw new IllegalArgumentException("UNSUPPORTED_EVENT");
        if (connection == null || !connection.isOpen())
            connection = factory.newConnection("cskb-outbox");
        try (Channel channel = connection.createChannel()) {
            channel.confirmSelect();
            var returned = new AtomicBoolean();
            channel.addReturnListener(message -> returned.set(true));
            var properties =
                    new AMQP.BasicProperties.Builder()
                            .contentType("application/json")
                            .contentEncoding("utf-8")
                            .deliveryMode(2)
                            .messageId(eventId)
                            .type(type)
                            .build();
            String exchange =
                    type.equals("document.ingest.v1") || type.equals("document.cleanup.v1")
                            ? "kb.commands"
                            : "kb.events";
            channel.basicPublish(
                    exchange, type, true, properties, encoded.getBytes(StandardCharsets.UTF_8));
            channel.waitForConfirmsOrDie(5000);
            if (returned.get()) throw new java.io.IOException("AMQP_UNROUTABLE_EVENT");
        }
    }

    public synchronized Connection connection() throws Exception {
        if (connection == null || !connection.isOpen())
            connection = factory.newConnection("cskb-control");
        return connection;
    }

    public static void topology(Channel channel) throws java.io.IOException {
        for (String exchange : java.util.List.of("kb.commands", "kb.events", "kb.dlx"))
            channel.exchangeDeclare(exchange, "direct", true);
        queue(channel, "kb.ingest.q", "kb.commands", "document.ingest.v1");
        queue(channel, "kb.cleanup.q", "kb.commands", "document.cleanup.v1");
        queue(channel, "kb.ingest-result.q", "kb.events", "document.ingest.completed.v1");
        channel.queueBind("kb.ingest-result.q", "kb.events", "document.ingest.failed.v1");
        queue(channel, "kb.cleanup-result.q", "kb.events", "document.cleanup.completed.v1");
        channel.queueBind("kb.cleanup-result.q", "kb.events", "document.cleanup.failed.v1");
    }

    private static void queue(Channel channel, String queue, String exchange, String routing)
            throws java.io.IOException {
        String dlq = queue.replace(".q", ".dlq");
        channel.queueDeclare(dlq, true, false, false, Map.of("x-queue-type", "quorum"));
        channel.queueBind(dlq, "kb.dlx", dlq);
        channel.queueDeclare(
                queue,
                true,
                false,
                false,
                Map.of(
                        "x-queue-type",
                        "quorum",
                        "x-dead-letter-exchange",
                        "kb.dlx",
                        "x-dead-letter-routing-key",
                        dlq));
        channel.queueBind(queue, exchange, routing);
    }

    public synchronized void close() throws Exception {
        if (connection != null) connection.close(2000);
    }
}
