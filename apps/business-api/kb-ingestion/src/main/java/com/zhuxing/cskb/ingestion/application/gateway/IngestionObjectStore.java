package com.zhuxing.cskb.ingestion.application.gateway;

import java.time.Instant;
import java.util.Map;

/** The adapter verifies bytes, MIME and SHA-256; ETag is never used as a checksum. */
public interface IngestionObjectStore {
    record UploadGrant(String url, Instant expiresAt, Map<String, String> headers) {}

    record VerifiedObject(
            String bucket,
            String key,
            String version,
            long size,
            String mime,
            String sha256,
            boolean immutable) {}

    record ReadGrant(String url, Instant expiresAt, String sha256) {}

    ReadGrant signRead(String bucket, String key, String version, String sha256, Instant expiresAt);

    UploadGrant presign(String bucket, String key, long exactSize, String mime, Instant expiresAt);

    VerifiedObject verifyAndSeal(String bucket, String key, long maxBytes);

    byte[] readVerified(String bucket, String key, String version, int maxBytes);
}
