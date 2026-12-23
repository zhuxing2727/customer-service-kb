package com.zhuxing.cskb.boot.reliability;

import static org.junit.jupiter.api.Assertions.*;

import com.rabbitmq.client.ConnectionFactory;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.platform.infrastructure.messaging.RabbitPublisher;
import com.zhuxing.cskb.platform.infrastructure.storage.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class StorageAndMessagingIT {
    private String env(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank())
            throw new IllegalStateException("REAL_SERVICE_CONFIGURATION_REQUIRED:" + key);
        return value;
    }

    private S3ObjectStorage storage(String user, String secret) {
        return new S3ObjectStorage(
                new S3Signer(
                        URI.create(env("S3_ENDPOINT_URL")),
                        env("S3_BUCKET"),
                        "us-east-1",
                        env(user),
                        env(secret),
                        Clock.systemUTC()));
    }

    @Test
    void signedUploadsBindActualBytesAndImmutableVersionsCanBeReadAndPurged() throws Exception {
        var javaStorage = storage("S3_ACCESS_KEY_ID", "S3_SECRET_ACCESS_KEY");
        var workerStorage = storage("S3_WORKER_ACCESS_KEY_ID", "S3_WORKER_SECRET_ACCESS_KEY");
        String suffix = UUID.randomUUID().toString();
        String key = "quarantine/1000/" + suffix + "/source.txt";
        byte[] input = "真实S3签名与内容哈希\n".getBytes(StandardCharsets.UTF_8);
        var grant =
                javaStorage.presignPut(
                        key,
                        "text/plain",
                        input.length,
                        S3Signer.sha256(input),
                        Duration.ofMinutes(1));
        var request = HttpRequest.newBuilder(grant.url()).timeout(Duration.ofSeconds(15));
        grant.requiredHeaders()
                .forEach(
                        (name, value) -> {
                            if (!name.equalsIgnoreCase("content-length"))
                                request.header(name, value);
                        });
        var client = HttpClient.newHttpClient();
        var uploaded =
                client.send(
                        request.PUT(HttpRequest.BodyPublishers.ofByteArray(input)).build(),
                        HttpResponse.BodyHandlers.discarding());
        assertTrue(
                uploaded.statusCode() >= 200 && uploaded.statusCode() < 300,
                "actual signed PUT status=" + uploaded.statusCode());
        var inspected = javaStorage.inspect(key, null, 1024);
        assertEquals(input.length, inspected.byteLength());
        assertEquals(S3Signer.sha256(input), inspected.sha256());
        assertThrows(
                BusinessException.class, () -> javaStorage.read(key, inspected.versionId(), 1));
        String original = "originals/1000/" + suffix + "/source.txt";
        try {
            var sealed = workerStorage.putImmutable(original, input, "text/plain");
            assertArrayEquals(input, javaStorage.read(original, sealed.versionId(), 1024));
            assertThrows(
                    BusinessException.class,
                    () ->
                            workerStorage.putImmutable(
                                    original,
                                    "other".getBytes(StandardCharsets.UTF_8),
                                    "text/plain"));
            var link =
                    javaStorage.presignGet(
                            original, sealed.versionId(), "source.txt", Duration.ofMinutes(1));
            assertArrayEquals(
                    input,
                    client.send(
                                    HttpRequest.newBuilder(link).GET().build(),
                                    HttpResponse.BodyHandlers.ofByteArray())
                            .body());
            workerStorage.deleteAllVersions(original);
            assertThrows(BusinessException.class, () -> javaStorage.inspect(original, null, 1024));
        } finally {
            workerStorage.deleteAllVersions(key);
            workerStorage.deleteAllVersions(original);
        }
    }

    private ConnectionFactory rabbit(String user, String secret) {
        var factory = new ConnectionFactory();
        factory.setHost("127.0.0.1");
        factory.setPort(15673);
        factory.setVirtualHost("/cskb-local");
        factory.setUsername(env(user));
        factory.setPassword(env(secret));
        factory.setConnectionTimeout(2000);
        return factory;
    }

    @Test
    void persistentMandatoryPublicationIsConfirmedAndDeliveryCanBeManuallyAcknowledged()
            throws Exception {
        String eventId = UUID.randomUUID().toString();
        byte[] body =
                ("{\"eventId\":\"" + eventId + "\",\"fixture\":true}")
                        .getBytes(StandardCharsets.UTF_8);
        try (var publisher = new RabbitPublisher(rabbit("RABBITMQ_USERNAME", "RABBITMQ_PASSWORD"));
                var worker =
                        rabbit("RABBITMQ_WORKER_USERNAME", "RABBITMQ_WORKER_PASSWORD")
                                .newConnection();
                var consumer = worker.createChannel()) {
            publisher.publish(
                    eventId, "document.ingest.v1", new String(body, StandardCharsets.UTF_8));
            var returned = new ArrayList<Long>();
            boolean found = false;
            try {
                for (int i = 0; i < 100; i++) {
                    var delivery = consumer.basicGet("kb.ingest.q", false);
                    if (delivery == null) break;
                    if (!eventId.equals(delivery.getProps().getMessageId())) {
                        returned.add(delivery.getEnvelope().getDeliveryTag());
                        continue;
                    }
                    assertEquals(2, delivery.getProps().getDeliveryMode());
                    assertArrayEquals(body, delivery.getBody());
                    consumer.basicAck(delivery.getEnvelope().getDeliveryTag(), false);
                    found = true;
                    break;
                }
                assertTrue(found, "confirmed event must be present in the durable queue");
            } finally {
                for (long tag : returned) consumer.basicNack(tag, false, true);
            }
        }
    }
}
