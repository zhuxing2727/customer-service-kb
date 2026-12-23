package com.zhuxing.cskb.knowledge.infrastructure.storage;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.Set;

/**
 * Evaluates the assertions used by the two frozen manifest-v1 schemas, including nested anchors.
 */
final class ManifestSchemaValidator {
    void validate(JsonNode schema, JsonNode value) {
        validate(schema, schema, value);
    }

    private void validate(JsonNode root, JsonNode schema, JsonNode value) {
        if (schema.has("$ref")) {
            String ref = schema.get("$ref").asText();
            require(ref.startsWith("#/"));
            JsonNode target = root.at(ref.substring(1));
            require(!target.isMissingNode());
            validate(root, target, value);
            return;
        }
        if (schema.has("type")) {
            JsonNode types = schema.get("type");
            boolean matches =
                    types.isArray()
                            ? java.util.stream.StreamSupport.stream(types.spliterator(), false)
                                    .anyMatch(t -> type(t.asText(), value))
                            : type(types.asText(), value);
            require(matches);
        }
        if (schema.has("const")) require(schema.get("const").equals(value));
        if (schema.has("enum")) {
            boolean found = false;
            for (JsonNode option : schema.get("enum")) found |= option.equals(value);
            require(found);
        }
        if (value.isObject()) {
            Set<String> allowed = new HashSet<>();
            schema.path("properties").fieldNames().forEachRemaining(allowed::add);
            if (schema.path("additionalProperties").isBoolean()
                    && !schema.get("additionalProperties").asBoolean()) {
                value.fieldNames().forEachRemaining(name -> require(allowed.contains(name)));
            }
            for (JsonNode name : schema.path("required")) require(value.has(name.asText()));
            for (String name : allowed)
                if (value.has(name))
                    validate(root, schema.get("properties").get(name), value.get(name));
        }
        if (value.isArray()) {
            if (schema.has("minItems")) require(value.size() >= schema.get("minItems").asInt());
            if (schema.has("maxItems")) require(value.size() <= schema.get("maxItems").asInt());
            if (schema.has("items"))
                for (JsonNode item : value) validate(root, schema.get("items"), item);
        }
        if (value.isTextual()) {
            String text = value.textValue();
            int length = text.codePointCount(0, text.length());
            if (schema.has("minLength")) require(length >= schema.get("minLength").asInt());
            if (schema.has("maxLength")) require(length <= schema.get("maxLength").asInt());
            if (schema.has("pattern"))
                require(
                        java.util.regex.Pattern.compile(schema.get("pattern").asText())
                                .matcher(text)
                                .find());
            if (schema.path("format").asText().equals("date-time")) OffsetDateTime.parse(text);
        }
        if (value.isNumber()) {
            BigDecimal number = value.decimalValue();
            if (schema.has("minimum"))
                require(number.compareTo(schema.get("minimum").decimalValue()) >= 0);
            if (schema.has("maximum"))
                require(number.compareTo(schema.get("maximum").decimalValue()) <= 0);
        }
    }

    private boolean type(String expected, JsonNode value) {
        return switch (expected) {
            case "object" -> value.isObject();
            case "array" -> value.isArray();
            case "string" -> value.isTextual();
            case "integer" -> value.isIntegralNumber();
            case "null" -> value.isNull();
            default -> false;
        };
    }

    private static void require(boolean condition) {
        if (!condition) throw new IllegalArgumentException("INVALID_MANIFEST_CONTRACT");
    }
}
