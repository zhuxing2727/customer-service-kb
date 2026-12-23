package com.zhuxing.cskb.ingestion.infrastructure.storage;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionObjectStore;
import com.zhuxing.cskb.platform.api.ObjectStorage;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Set;
import java.util.zip.ZipInputStream;

public final class VerifiedUploadObjectStore implements IngestionObjectStore {
    private final ObjectStorage storage;
    private final ObjectStorage promotion;
    private final String bucket;
    private final Clock clock;

    public VerifiedUploadObjectStore(
            ObjectStorage storage, ObjectStorage promotion, String bucket, Clock clock) {
        this.storage = storage;
        this.promotion = promotion;
        this.bucket = bucket;
        this.clock = clock;
    }

    public UploadGrant presign(
            String bucket, String key, long exactSize, String mime, Instant expiresAt) {
        requireBucket(bucket);
        if (!key.matches("quarantine/[1-9][0-9]{0,19}/[1-9][0-9]{0,19}/original"))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        Duration ttl = Duration.between(clock.instant(), expiresAt);
        if (ttl.isNegative() || ttl.isZero())
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        var grant = storage.presignPut(key, mime, exactSize, null, ttl);
        return new UploadGrant(grant.url().toString(), expiresAt, grant.requiredHeaders());
    }

    public ReadGrant signRead(
            String bucket, String key, String version, String sha, Instant expiresAt) {
        requireBucket(bucket);
        if (sha == null || !sha.matches("[a-f0-9]{64}"))
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        return new ReadGrant(
                storage.presignGet(
                                key,
                                version,
                                "source",
                                Duration.between(clock.instant(), expiresAt))
                        .toString(),
                expiresAt,
                sha);
    }

    public VerifiedObject verifyAndSeal(String bucket, String key, long maxBytes) {
        requireBucket(bucket);
        if (!key.matches("quarantine/[1-9][0-9]{0,19}/[1-9][0-9]{0,19}/original")
                || maxBytes < 1
                || maxBytes > 20L * 1024 * 1024)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var observed = storage.inspect(key, null, (int) maxBytes);
        byte[] bytes = storage.read(key, observed.versionId(), (int) maxBytes);
        String sha = sha(bytes);
        if (bytes.length != observed.byteLength() || !sha.equals(observed.sha256()))
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        String mime = detect(bytes, observed.contentType());
        String[] parts = key.split("/");
        String sealedKey = "originals/" + parts[1] + "/" + parts[2] + "/source-" + sha;
        ObjectStorage.StoredObject sealed;
        try {
            sealed = promotion.putImmutable(sealedKey, bytes, mime);
        } catch (BusinessException conflict) {
            if (conflict.code() != ErrorCode.VERSION_CONFLICT) throw conflict;
            sealed = storage.inspect(sealedKey, null, (int) maxBytes);
            if (!sha.equals(sealed.sha256())
                    || sealed.byteLength() != bytes.length
                    || !mime.equals(sealed.contentType()))
                throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        }
        return new VerifiedObject(
                bucket,
                sealed.objectKey(),
                sealed.versionId() == null ? "null" : sealed.versionId(),
                sealed.byteLength(),
                mime,
                sha,
                true);
    }

    private void requireBucket(String value) {
        if (!bucket.equals(value)) throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
    }

    public byte[] readVerified(String bucket, String key, String version, int maxBytes) {
        requireBucket(bucket);
        if (!key.startsWith("originals/")
                || version == null
                || maxBytes < 1
                || maxBytes > 20 * 1024 * 1024)
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        return storage.read(key, version, maxBytes);
    }

    static String detect(byte[] bytes, String declared) {
        if (bytes.length == 0) throw new BusinessException(ErrorCode.UNSUPPORTED_FILE);
        if ("application/pdf".equals(declared)) {
            if (bytes.length < 5
                    || !new String(bytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-"))
                throw new BusinessException(ErrorCode.UNSUPPORTED_FILE);
            return declared;
        }
        if ("application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                .equals(declared)) {
            boolean contentTypes = false, document = false;
            long expanded = 0;
            int entries = 0;
            try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    if (++entries > 2000
                            || entry.getName().contains("..")
                            || entry.getName().startsWith("/"))
                        throw new BusinessException(ErrorCode.UNSUPPORTED_FILE);
                    contentTypes |= entry.getName().equals("[Content_Types].xml");
                    document |= entry.getName().equals("word/document.xml");
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = zip.read(buffer)) >= 0) {
                        expanded += count;
                        if (expanded > 64L * 1024 * 1024
                                || expanded > Math.max(1048576L, bytes.length * 100L))
                            throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
                    }
                }
            } catch (java.io.IOException e) {
                throw new BusinessException(ErrorCode.UNSUPPORTED_FILE);
            }
            if (!contentTypes || !document) throw new BusinessException(ErrorCode.UNSUPPORTED_FILE);
            return declared;
        }
        if (!Set.of("text/plain", "text/markdown").contains(declared))
            throw new BusinessException(ErrorCode.UNSUPPORTED_FILE);
        try {
            StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
        } catch (CharacterCodingException e) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_FILE);
        }
        for (byte b : bytes)
            if ((b >= 0 && b < 32) && b != 9 && b != 10 && b != 13)
                throw new BusinessException(ErrorCode.UNSUPPORTED_FILE);
        return declared;
    }

    private static String sha(byte[] b) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
