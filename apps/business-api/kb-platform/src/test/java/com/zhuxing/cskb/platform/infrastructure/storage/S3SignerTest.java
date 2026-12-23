package com.zhuxing.cskb.platform.infrastructure.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.time.*;
import java.util.Map;
import org.junit.jupiter.api.Test;

class S3SignerTest {
    private S3Signer signer() {
        return new S3Signer(
                URI.create("http://127.0.0.1:19000"),
                "cskb-local",
                "us-east-1",
                "fixture-access",
                "fixture-secret",
                Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void signsDeterministicallyAndBindsHeadersAndObjectVersion() {
        var signer = signer();
        var url =
                signer.presign(
                        "GET",
                        "originals/1000/9100/source",
                        Map.of("versionId", "a+b/c"),
                        Map.of(),
                        Duration.ofSeconds(60));
        assertEquals(
                url,
                signer.presign(
                        "GET",
                        "originals/1000/9100/source",
                        Map.of("versionId", "a+b/c"),
                        Map.of(),
                        Duration.ofSeconds(60)));
        assertTrue(url.toString().contains("versionId=a%2Bb%2Fc"));
        assertTrue(url.toString().contains("X-Amz-SignedHeaders=host"));
        assertNotEquals(
                url,
                signer.presign(
                        "GET",
                        "originals/1000/9100/other",
                        Map.of("versionId", "a+b/c"),
                        Map.of(),
                        Duration.ofSeconds(60)));
        assertEquals("%E4%B8%AD%E6%96%87%20%2A~", S3Signer.encode("中文 *~"));
    }

    @Test
    void rejectsUnscopedKeysAndOverlongTtlAndHeaderInjection() {
        var signer = signer();
        for (String key : java.util.List.of("other/file", "artifacts/../secret", "artifacts/a//b"))
            assertThrows(
                    IllegalArgumentException.class,
                    () -> signer.presign("GET", key, Map.of(), Map.of(), Duration.ofSeconds(60)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        signer.presign(
                                "GET",
                                "artifacts/1/a",
                                Map.of(),
                                Map.of(),
                                Duration.ofSeconds(301)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        signer.presign(
                                "GET",
                                "artifacts/1/a",
                                Map.of(),
                                Map.of("content-type", "x\r\ny:z"),
                                Duration.ofSeconds(60)));
    }
}
