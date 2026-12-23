package com.zhuxing.cskb.ingestion.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import java.nio.charset.StandardCharsets;

public final class IngestionJson {
    private final ObjectMapper mapper;

    public IngestionJson(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public ObjectNode object(String text) {
        try {
            if (text == null || text.getBytes(StandardCharsets.UTF_8).length > 262144)
                throw new IllegalArgumentException();
            JsonNode n = mapper.readTree(text);
            if (!n.isObject() || n.path("schemaVersion").asInt() != 1)
                throw new IllegalArgumentException();
            return (ObjectNode) n;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    public ObjectNode fresh() {
        return mapper.createObjectNode().put("schemaVersion", 1);
    }

    public String write(JsonNode node) {
        String result = node.toString();
        if (result.getBytes(StandardCharsets.UTF_8).length > 262144)
            throw new BusinessException(ErrorCode.REQUEST_TOO_LARGE);
        return result;
    }
}
