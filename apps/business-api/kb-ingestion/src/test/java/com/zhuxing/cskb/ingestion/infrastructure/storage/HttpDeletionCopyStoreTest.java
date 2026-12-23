package com.zhuxing.cskb.ingestion.infrastructure.storage;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.zhuxing.cskb.common.error.BusinessException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class HttpDeletionCopyStoreTest {
    @Test
    void realHttpZeroIndicesIsAcceptedButIncompleteShardProofIsRejected() throws Exception {
        var response =
                new AtomicReference<>(
                        "{\"count\":0,\"_shards\":{\"total\":0,\"successful\":0,\"failed\":0}}");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var query = new AtomicReference<String>();
        var path = new AtomicReference<String>();
        server.createContext(
                "/",
                exchange -> {
                    query.set(exchange.getRequestURI().getQuery());
                    path.set(exchange.getRequestURI().getPath());
                    byte[] body = response.get().getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    try (var output = exchange.getResponseBody()) {
                        output.write(body);
                    }
                });
        server.start();
        try {
            var client =
                    new HttpDeletionCopyStore(
                            (m, k, q) -> {
                                throw new AssertionError();
                            },
                            URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                            "kb_chunks_",
                            null,
                            null,
                            new ObjectMapper());
            assertTrue(client.searchScopeAbsent("1000", List.of("2000"), List.of()));
            assertEquals("/kb_chunks_*/_count", path.get());
            assertTrue(query.get().contains("ignore_unavailable=true"));
            assertTrue(query.get().contains("allow_no_indices=true"));
            response.set("{\"count\":0}");
            assertThrows(
                    BusinessException.class,
                    () -> client.searchScopeAbsent("1000", List.of("2000"), List.of()));
            response.set("{\"count\":0,\"_shards\":{\"total\":1,\"successful\":0,\"failed\":1}}");
            assertThrows(
                    BusinessException.class,
                    () -> client.searchScopeAbsent("1000", List.of("2000"), List.of()));
            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            new HttpDeletionCopyStore(
                                    null,
                                    URI.create("http://localhost"),
                                    "*",
                                    null,
                                    null,
                                    new ObjectMapper()));
        } finally {
            server.stop(0);
        }
    }
}
