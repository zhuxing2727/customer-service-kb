package com.zhuxing.cskb.governance.domain.model;

public record ControlledProfile(
        String id,
        String name,
        String modelType,
        String providerCode,
        String modelName,
        int profileRevision,
        int maxInputTokens,
        Integer maxOutputTokens,
        Integer embeddingDimension,
        String configSignature,
        String status) {}
