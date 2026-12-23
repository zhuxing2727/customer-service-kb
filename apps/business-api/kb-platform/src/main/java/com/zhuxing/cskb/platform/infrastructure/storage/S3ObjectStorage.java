package com.zhuxing.cskb.platform.infrastructure.storage;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.platform.api.ObjectStorage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

public final class S3ObjectStorage implements ObjectStorage {
    private static final int MAX_READ_BYTES = 40 * 1024 * 1024;
    private final S3Signer signer;
    private final S3Signer uploadSigner;
    private final HttpClient client;

    public S3ObjectStorage(S3Signer signer) {
        this(signer, signer);
    }

    public S3ObjectStorage(S3Signer signer, S3Signer uploadSigner) {
        this.signer = signer;
        this.uploadSigner = uploadSigner;
        this.client =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
    }

    public SignedRequest presignPut(String key, String mime, long bytes, String sha, Duration ttl) {
        S3Signer.validateKey(key);
        if (!key.startsWith("quarantine/")
                || bytes < 1
                || bytes > 20L * 1024 * 1024
                || (sha != null && !sha.matches("[a-f0-9]{64}")))
            throw new IllegalArgumentException("INVALID_UPLOAD_CONSTRAINTS");
        var headers = new TreeMap<String, String>();
        headers.put("content-type", mime);
        headers.put("content-length", Long.toString(bytes));
        if (sha != null)
            headers.put(
                    "x-amz-checksum-sha256",
                    Base64.getEncoder().encodeToString(java.util.HexFormat.of().parseHex(sha)));
        return new SignedRequest(uploadSigner.presign("PUT", key, Map.of(), headers, ttl), headers);
    }

    public URI presignGet(String key, String version, String filename, Duration ttl) {
        if (key.startsWith("quarantine/"))
            throw new IllegalArgumentException("QUARANTINE_DOWNLOAD_FORBIDDEN");
        var query = version(version);
        String safe = filename == null ? "document" : filename.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.length() > 120) safe = safe.substring(0, 120);
        query.put("response-content-disposition", "attachment; filename=\"" + safe + "\"");
        query.put("response-content-type", "application/octet-stream");
        return signer.presign("GET", key, query, Map.of(), ttl);
    }

    public StoredObject inspect(String key, String version, int maxBytes) {
        var result = request("GET", key, version(version), Map.of(), null, maxBytes);
        return new StoredObject(
                key,
                result.version(),
                result.value().length,
                S3Signer.sha256(result.value()),
                result.mime());
    }

    public byte[] read(String key, String version, int maxBytes) {
        return request("GET", key, version(version), Map.of(), null, maxBytes).value();
    }

    public StoredObject putImmutable(String key, byte[] value, String mime) {
        if (!key.startsWith("artifacts/") && !key.startsWith("originals/"))
            throw new IllegalArgumentException("IMMUTABLE_OBJECT_PREFIX_REQUIRED");
        if (value.length > 32 * 1024 * 1024)
            throw new IllegalArgumentException("OBJECT_SIZE_LIMIT");
        var result =
                request(
                        "PUT",
                        key,
                        Map.of(),
                        Map.of("if-none-match", "*", "content-type", mime),
                        value,
                        8192);
        return new StoredObject(key, result.version(), value.length, S3Signer.sha256(value), mime);
    }

    public void deleteAllVersions(String key) {
        S3Signer.validateKey(key);
        String keyMarker = null, versionMarker = null;
        for (int page = 0; page < 1000; page++) {
            var query = new TreeMap<String, String>();
            query.put("versions", "");
            query.put("prefix", key);
            query.put("max-keys", "100");
            if (keyMarker != null) query.put("key-marker", keyMarker);
            if (versionMarker != null) query.put("version-id-marker", versionMarker);
            var result = request("GET", "", query, Map.of(), null, 1024 * 1024);
            var xml = xml(result.value());
            for (String type : java.util.List.of("Version", "DeleteMarker")) {
                var nodes = xml.getElementsByTagName(type);
                for (int i = 0; i < nodes.getLength(); i++) {
                    var item = (org.w3c.dom.Element) nodes.item(i);
                    String found = item.getElementsByTagName("Key").item(0).getTextContent();
                    if (!found.equals(key)) continue;
                    String version =
                            item.getElementsByTagName("VersionId").item(0).getTextContent();
                    request("DELETE", key, Map.of("versionId", version), Map.of(), null, 8192);
                }
            }
            if (!"true".equals(xmlText(xml, "IsTruncated"))) return;
            String nextKey = xmlText(xml, "NextKeyMarker");
            String nextVersion = xmlText(xml, "NextVersionIdMarker");
            if (nextKey == null
                    || nextKey.isBlank()
                    || java.util.Objects.equals(nextKey, keyMarker)
                            && java.util.Objects.equals(nextVersion, versionMarker))
                throw new IllegalArgumentException("INVALID_STORAGE_PAGINATION");
            keyMarker = nextKey;
            versionMarker = nextVersion;
        }
        throw new IllegalStateException("OBJECT_VERSION_CLEANUP_LIMIT");
    }

    private static String xmlText(org.w3c.dom.Document document, String name) {
        var values = document.getElementsByTagName(name);
        return values.getLength() == 0 ? null : values.item(0).getTextContent();
    }

    private record Response(byte[] value, String version, String mime) {}

    private Response request(
            String method,
            String key,
            Map<String, String> query,
            Map<String, String> headers,
            byte[] body,
            int maxBytes) {
        if (maxBytes < 0 || maxBytes > MAX_READ_BYTES)
            throw new IllegalArgumentException("INVALID_READ_LIMIT");
        byte[] payload = body == null ? new byte[0] : body;
        var builder =
                HttpRequest.newBuilder(signer.uri(key, query)).timeout(Duration.ofSeconds(30));
        signer.sign(method, key, query, headers, S3Signer.sha256(payload)).forEach(builder::header);
        builder.method(
                method,
                body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body));
        try {
            var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                if (response.statusCode() == 404)
                    throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
                if (response.statusCode() == 412)
                    throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                if (response.statusCode() < 200 || response.statusCode() >= 300)
                    throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
                if (response.headers().firstValueAsLong("content-length").orElse(0) > maxBytes)
                    throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
                byte[] data = stream.readNBytes(maxBytes + 1);
                if (data.length > maxBytes) throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
                return new Response(
                        data,
                        response.headers().firstValue("x-amz-version-id").orElse(null),
                        response.headers()
                                .firstValue("content-type")
                                .orElse("application/octet-stream"));
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        } catch (java.io.IOException ex) {
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        }
    }

    private static TreeMap<String, String> version(String version) {
        var result = new TreeMap<String, String>();
        if (version != null && !version.isBlank()) result.put("versionId", version);
        return result;
    }

    private static org.w3c.dom.Document xml(byte[] data) {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(data));
        } catch (Exception ex) {
            throw new IllegalArgumentException("INVALID_STORAGE_RESPONSE", ex);
        }
    }
}
