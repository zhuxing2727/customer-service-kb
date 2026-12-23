package com.zhuxing.cskb.platform.api;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

public interface ObjectStorage {
    record SignedRequest(URI url, Map<String, String> requiredHeaders) {}

    record StoredObject(
            String objectKey,
            String versionId,
            long byteLength,
            String sha256,
            String contentType) {}

    SignedRequest presignPut(
            String key, String contentType, long bytes, String sha256, Duration ttl);

    URI presignGet(String key, String version, String downloadName, Duration ttl);

    StoredObject inspect(String key, String version, int maxBytes);

    byte[] read(String key, String version, int maxBytes);

    StoredObject putImmutable(String key, byte[] value, String contentType);

    void deleteAllVersions(String key);
}
