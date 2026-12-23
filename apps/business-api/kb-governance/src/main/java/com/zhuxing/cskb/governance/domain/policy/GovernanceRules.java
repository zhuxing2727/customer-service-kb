package com.zhuxing.cskb.governance.domain.policy;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.governance.domain.model.*;
import java.math.BigDecimal;
import java.util.Set;

public final class GovernanceRules {
    private GovernanceRules() {}

    public static void require(boolean condition, ErrorCode code) {
        if (!condition) {
            throw new BusinessException(code);
        }
    }

    public static long tokens(long input, long output) {
        require(
                input >= 0 && output >= 0 && input <= Long.MAX_VALUE - output,
                ErrorCode.VALIDATION_ERROR);
        return input + output;
    }

    public static void owner(String turn, String job) {
        require((turn == null) != (job == null), ErrorCode.VALIDATION_ERROR);
    }

    public static void purpose(String purpose) {
        require(
                purpose != null
                        && Set.of(
                                        "CHAT",
                                        "REWRITE",
                                        "QUERY_EMBEDDING",
                                        "DOCUMENT_EMBEDDING",
                                        "RERANK")
                                .contains(purpose),
                ErrorCode.VALIDATION_ERROR);
    }

    public static String modelType(String purpose) {
        purpose(purpose);
        return switch (purpose) {
            case "CHAT", "REWRITE" -> "CHAT";
            case "RERANK" -> "RERANK";
            default -> "EMBEDDING";
        };
    }

    public static void profile(
            ControlledProfile p, int revision, String signature, String purpose) {
        require(p != null && "ACTIVE".equals(p.status()), ErrorCode.RESOURCE_UNAVAILABLE);
        require(
                p.profileRevision() == revision
                        && p.configSignature().equals(signature)
                        && p.modelType().equals(modelType(purpose)),
                ErrorCode.VERSION_CONFLICT);
        require(
                (!"CHAT".equals(p.modelType())
                                || p.maxOutputTokens() != null && p.maxOutputTokens() > 0)
                        && (!"EMBEDDING".equals(p.modelType()) || p.maxOutputTokens() == null)
                        && ("EMBEDDING".equals(p.modelType()) || p.embeddingDimension() == null),
                ErrorCode.FEATURE_DISABLED);
        require(
                p.maxInputTokens() > 0
                        && (!"EMBEDDING".equals(p.modelType())
                                || p.embeddingDimension() != null && p.embeddingDimension() > 0),
                ErrorCode.FEATURE_DISABLED);
    }

    public static void capacity(QuotaAccount q, long tokens, BigDecimal cost, String currency) {
        require(
                q != null && q.enabled() && q.currency().equals(currency),
                ErrorCode.QUOTA_EXCEEDED);
        require(
                tokens >= 0
                        && cost.signum() >= 0
                        && tokens <= q.tokenLimit() - q.spentTokens() - q.reservedTokens()
                        && q.reservedRequests() < q.requestLimit() - q.spentRequests()
                        && cost.compareTo(
                                        q.costLimit()
                                                .subtract(q.spentCost())
                                                .subtract(q.reservedCost()))
                                <= 0,
                ErrorCode.QUOTA_EXCEEDED);
    }

    public static void limits(
            QuotaAccount q, long requests, long tokens, BigDecimal cost, int concurrency) {
        require(
                requests >= 0
                        && tokens >= 0
                        && cost.signum() >= 0
                        && cost.scale() <= 8
                        && cost.precision() <= 18
                        && concurrency > 0,
                ErrorCode.VALIDATION_ERROR);
        require(
                requests >= Math.addExact(q.spentRequests(), q.reservedRequests())
                        && tokens >= Math.addExact(q.spentTokens(), q.reservedTokens())
                        && cost.compareTo(q.spentCost().add(q.reservedCost())) >= 0,
                ErrorCode.VERSION_CONFLICT);
    }
}
