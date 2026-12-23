package com.zhuxing.cskb.ingestion.infrastructure.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.platform.api.ObjectStorage;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class VerifiedUploadObjectStoreTest {
    private final ObjectStorage ordinary = mock(ObjectStorage.class);
    private final ObjectStorage promotion = mock(ObjectStorage.class);
    private final VerifiedUploadObjectStore store =
            new VerifiedUploadObjectStore(
                    ordinary,
                    promotion,
                    "fixture",
                    Clock.fixed(Instant.parse("2026-12-07T00:00:00Z"), ZoneOffset.UTC));

    @Test
    void promotionUsesIndependentCredentialsAndPinsTheInspectedVersion() throws Exception {
        byte[] content = "actual uploaded bytes".getBytes(StandardCharsets.UTF_8);
        String hash =
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        String key = "quarantine/1000/2000/original";
        String sealed = "originals/1000/2000/source-" + hash;
        when(ordinary.inspect(key, null, 1024))
                .thenReturn(
                        new ObjectStorage.StoredObject(
                                key, "upload-v1", content.length, hash, "text/plain"));
        when(ordinary.read(key, "upload-v1", 1024)).thenReturn(content);
        when(promotion.putImmutable(sealed, content, "text/plain"))
                .thenReturn(
                        new ObjectStorage.StoredObject(
                                sealed, "sealed-v1", content.length, hash, "text/plain"));
        var result = store.verifyAndSeal("fixture", key, 1024);
        assertEquals(sealed, result.key());
        assertEquals("sealed-v1", result.version());
        assertEquals(hash, result.sha256());
        verify(promotion).putImmutable(sealed, content, "text/plain");
        verify(ordinary, never()).putImmutable(anyString(), any(), anyString());
    }

    @Test
    void changedBytesAfterInspectionNeverReachImmutablePromotion() {
        String key = "quarantine/1000/2000/original";
        when(ordinary.inspect(key, null, 1024))
                .thenReturn(
                        new ObjectStorage.StoredObject(key, "v1", 3, "a".repeat(64), "text/plain"));
        when(ordinary.read(key, "v1", 1024)).thenReturn(new byte[] {65, 66, 67});
        assertThrows(BusinessException.class, () -> store.verifyAndSeal("fixture", key, 1024));
        verifyNoInteractions(promotion);
    }

    @Test
    void mimeDeclarationsDoNotPermitBinaryTextInvalidUtf8OrForgedPdf() {
        assertThrows(
                BusinessException.class,
                () -> VerifiedUploadObjectStore.detect(new byte[] {0}, "text/plain"));
        assertThrows(
                BusinessException.class,
                () ->
                        VerifiedUploadObjectStore.detect(
                                new byte[] {(byte) 0xc0, (byte) 0xaf}, "text/plain"));
        assertThrows(
                BusinessException.class,
                () ->
                        VerifiedUploadObjectStore.detect(
                                "not pdf".getBytes(StandardCharsets.UTF_8), "application/pdf"));
        assertEquals(
                "text/markdown",
                VerifiedUploadObjectStore.detect(
                        "# title".getBytes(StandardCharsets.UTF_8), "text/markdown"));
    }
}
