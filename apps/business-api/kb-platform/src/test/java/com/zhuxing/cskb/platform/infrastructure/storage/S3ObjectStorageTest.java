package com.zhuxing.cskb.platform.infrastructure.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.junit.jupiter.api.Test;

class S3ObjectStorageTest {
    @Test
    void readsNormalizedObjectsWithinTheFortyMiBValidationLimit() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    exchange.getRequestBody().close();
                    byte[] response = "stored".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, response.length);
                    try (var body = exchange.getResponseBody()) {
                        body.write(response);
                    }
                });
        server.start();
        try {
            var signer =
                    new S3Signer(
                            URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                            "cskb-local",
                            "us-east-1",
                            "fixture-access",
                            "fixture-secret",
                            Clock.systemUTC());
            var storage = new S3ObjectStorage(signer);

            assertArrayEquals(
                    "stored".getBytes(StandardCharsets.UTF_8),
                    storage.read("artifacts/1000/9000/9001/normalized", null, 40 * 1024 * 1024));
            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            storage.read(
                                    "artifacts/1000/9000/9001/normalized",
                                    null,
                                    40 * 1024 * 1024 + 1));
        } finally {
            server.stop(0);
        }
    }
}
