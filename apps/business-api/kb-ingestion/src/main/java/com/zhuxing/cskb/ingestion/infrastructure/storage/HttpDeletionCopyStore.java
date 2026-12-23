package com.zhuxing.cskb.ingestion.infrastructure.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.application.gateway.DeletionCopyStore;
import com.zhuxing.cskb.ingestion.application.gateway.DeletionStorageSigning;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

/** Uses separate deletion S3 credentials. It lists and deletes all versions AND delete markers. */
public final class HttpDeletionCopyStore implements DeletionCopyStore {
    private final DeletionStorageSigning signing;
    private final URI search;
    private final String indexPattern;
    private final String authorization;
    private final ObjectMapper mapper;
    private final HttpClient client;

    public HttpDeletionCopyStore(
            DeletionStorageSigning signing,
            URI search,
            String indexPrefix,
            String user,
            String password,
            ObjectMapper mapper) {
        this(signing, search, indexPrefix, user, password, mapper, null);
    }

    public HttpDeletionCopyStore(
            DeletionStorageSigning signing,
            URI search,
            String indexPrefix,
            String user,
            String password,
            ObjectMapper mapper,
            javax.net.ssl.SSLContext sslContext) {
        if (search.getHost() == null
                || search.getUserInfo() != null
                || search.getQuery() != null
                || search.getFragment() != null
                || !List.of("http", "https").contains(search.getScheme())
                || indexPrefix == null
                || !indexPrefix.equals("kb_chunks_"))
            throw new IllegalArgumentException("INVALID_DELETION_SEARCH_CONFIGURATION");
        this.signing = signing;
        this.search = URI.create(search.toString().replaceAll("/+$", "") + "/");
        this.indexPattern = indexPrefix + "*";
        this.mapper = mapper;
        this.authorization =
                user == null || user.isBlank()
                        ? null
                        : "Basic "
                                + Base64.getEncoder()
                                        .encodeToString(
                                                (user + ":" + Objects.requireNonNull(password))
                                                        .getBytes(StandardCharsets.UTF_8));
        var http =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .followRedirects(HttpClient.Redirect.NEVER);
        if (sslContext != null) http.sslContext(sslContext);
        this.client = http.build();
    }

    public void deleteObjectPrefixes(String tenant, List<String> prefixes) {
        for (String prefix : prefixes) {
            validate(tenant, prefix);
            for (int page = 0; page < 1000; page++) {
                var versions = versions(prefix);
                if (versions.isEmpty()) break;
                for (var v : versions)
                    storage("DELETE", v.key(), Map.of("versionId", v.version()), 8192);
                if (page == 999) fail();
            }
            if (!versions(prefix).isEmpty()) fail();
        }
    }

    public boolean objectPrefixesAbsent(String tenant, List<String> prefixes) {
        for (String prefix : prefixes) {
            validate(tenant, prefix);
            if (!versions(prefix).isEmpty()) return false;
        }
        return true;
    }

    private record Version(String key, String version) {}

    private List<Version> versions(String prefix) {
        byte[] bytes =
                storage(
                        "GET",
                        "",
                        Map.of("versions", "", "prefix", prefix, "max-keys", "100"),
                        1048576);
        try {
            var f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var xml = f.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(bytes));
            var list = new ArrayList<Version>();
            for (String type : List.of("Version", "DeleteMarker")) {
                var nodes = xml.getElementsByTagName(type);
                for (int i = 0; i < nodes.getLength(); i++) {
                    var e = (org.w3c.dom.Element) nodes.item(i);
                    String key = e.getElementsByTagName("Key").item(0).getTextContent();
                    String version = e.getElementsByTagName("VersionId").item(0).getTextContent();
                    if (!key.startsWith(prefix) || version.isBlank()) fail();
                    list.add(new Version(key, version));
                }
            }
            if (list.isEmpty()
                    && xml.getElementsByTagName("IsTruncated").getLength() > 0
                    && "true"
                            .equals(
                                    xml.getElementsByTagName("IsTruncated")
                                            .item(0)
                                            .getTextContent())) fail();
            return list;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        }
    }

    private byte[] storage(String method, String key, Map<String, String> query, int limit) {
        var signed = signing.sign(method, key, query);
        var b = HttpRequest.newBuilder(signed.uri()).timeout(Duration.ofSeconds(20));
        signed.headers().forEach(b::header);
        return send(b.method(method, HttpRequest.BodyPublishers.noBody()).build(), limit);
    }

    public void deleteSearchScope(String tenant, List<String> documents, List<String> kbs) {
        if (documents.isEmpty() && kbs.isEmpty()) return;
        var response =
                search(
                        "_delete_by_query?refresh=true&conflicts=proceed&wait_for_completion=true&ignore_unavailable=true&allow_no_indices=true",
                        query(tenant, documents, kbs));
        if (response.path("timed_out").asBoolean()
                || response.path("version_conflicts").asLong() != 0
                || !response.path("failures").isArray()
                || !response.path("failures").isEmpty()) fail();
    }

    public boolean searchScopeAbsent(String tenant, List<String> documents, List<String> kbs) {
        if (documents.isEmpty() && kbs.isEmpty()) return true;
        var response =
                search(
                        "_count?ignore_unavailable=true&allow_no_indices=true",
                        query(tenant, documents, kbs));
        var shards = response.path("_shards");
        if (!response.path("count").isIntegralNumber()
                || response.path("count").asLong() < 0
                || !shards.path("failed").isIntegralNumber()
                || shards.path("failed").asInt() != 0
                || !shards.path("total").isIntegralNumber()
                || !shards.path("successful").isIntegralNumber()
                || shards.path("total").asInt() < 0
                || shards.path("successful").asInt() != shards.path("total").asInt()) fail();
        return response.path("count").asLong() == 0;
    }

    private com.fasterxml.jackson.databind.node.ObjectNode query(
            String tenant, List<String> docs, List<String> kbs) {
        new ResourceId(tenant);
        docs.forEach(ResourceId::new);
        kbs.forEach(ResourceId::new);
        var root = mapper.createObjectNode();
        var bool = root.putObject("query").putObject("bool");
        bool.putArray("filter").addObject().putObject("term").put("tenant_id", tenant);
        var should = bool.putArray("should");
        if (!docs.isEmpty()) {
            var a = should.addObject().putObject("terms").putArray("document_id");
            docs.forEach(a::add);
        }
        if (!kbs.isEmpty()) {
            var a = should.addObject().putObject("terms").putArray("kb_id");
            kbs.forEach(a::add);
        }
        bool.put("minimum_should_match", 1);
        return root;
    }

    private com.fasterxml.jackson.databind.JsonNode search(
            String suffix, com.fasterxml.jackson.databind.JsonNode body) {
        var b =
                HttpRequest.newBuilder(search.resolve(indexPattern + "/" + suffix))
                        .timeout(Duration.ofSeconds(30))
                        .header("Content-Type", "application/json");
        if (authorization != null) b.header("Authorization", authorization);
        byte[] result =
                send(
                        b.POST(
                                        HttpRequest.BodyPublishers.ofString(
                                                body.toString(), StandardCharsets.UTF_8))
                                .build(),
                        1048576);
        try {
            return mapper.readTree(result);
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        }
    }

    private byte[] send(HttpRequest request, int limit) {
        try {
            var r = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = r.body()) {
                if (r.statusCode() < 200 || r.statusCode() >= 300) fail();
                var bytes = stream.readNBytes(limit + 1);
                if (bytes.length > limit) fail();
                return bytes;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        }
    }

    private static void validate(String tenant, String prefix) {
        new ResourceId(tenant);
        if (prefix == null
                || prefix.length() > 512
                || prefix.contains("..")
                || prefix.contains("//")
                || !prefix.matches(
                        "(quarantine|originals|artifacts)/"
                                + tenant
                                + "/[1-9][0-9]{0,19}/[A-Za-z0-9._/-]*"))
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
    }

    private static void fail() {
        throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
    }
}
