package com.zhuxing.cskb.platform.infrastructure.idempotency;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.TreeSet;

/** Versioned canonical UTF-8 JSON: sorted keys, preserved array order, finite numbers. */
public final class CanonicalRequest {
    private final ObjectMapper json;

    public CanonicalRequest(ObjectMapper json) {
        this.json = json;
    }

    public String hash(Object request) {
        try {
            byte[] value = json.writeValueAsBytes(sorted(json.valueToTree(request), 0));
            if (value.length > 262144)
                throw new IllegalArgumentException("IDEMPOTENCY_BODY_TOO_LARGE");
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update("cskb-request-v1\n".getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest(value));
        } catch (java.security.NoSuchAlgorithmException
                | com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalArgumentException("INVALID_CANONICAL_REQUEST", ex);
        }
    }

    private JsonNode sorted(JsonNode value, int depth) {
        if (depth > 32) throw new IllegalArgumentException("IDEMPOTENCY_BODY_TOO_DEEP");
        if (value.isObject()) {
            ObjectNode result = json.createObjectNode();
            var names = new TreeSet<String>();
            value.fieldNames().forEachRemaining(names::add);
            for (String name : names) result.set(name, sorted(value.get(name), depth + 1));
            return result;
        }
        if (value.isArray()) {
            ArrayNode result = json.createArrayNode();
            value.forEach(item -> result.add(sorted(item, depth + 1)));
            return result;
        }
        if (value.isFloatingPointNumber()) {
            if (!Double.isFinite(value.doubleValue()))
                throw new IllegalArgumentException("NON_FINITE_NUMBER");
            return json.getNodeFactory().numberNode(value.decimalValue().stripTrailingZeros());
        }
        return value;
    }
}
