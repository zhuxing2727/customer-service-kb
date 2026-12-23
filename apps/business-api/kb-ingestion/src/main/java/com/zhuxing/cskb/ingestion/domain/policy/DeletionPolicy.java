package com.zhuxing.cskb.ingestion.domain.policy;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.ingestion.domain.model.DeletionStep;
import java.util.List;
import java.util.Set;

public final class DeletionPolicy {
    public static final List<String> STAGES =
            List.of(
                    "BLOCK_ACCESS",
                    "EXPORT_LEDGER",
                    "CANCEL_INFLIGHT",
                    "SEARCH_ALL_BUILDS",
                    "OBJECT_ALL_VERSIONS",
                    "DB_TEXT_AND_DERIVED",
                    "VERIFY",
                    "COMPLETE");

    private DeletionPolicy() {}

    public static void resource(String type, String reason) {
        if (!Set.of("DOCUMENT", "KB", "CHAT", "PRIVACY").contains(type)
                || reason == null
                || !reason.matches("[A-Z][A-Z0-9_]{0,63}"))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }

    public static boolean ready(String stage, List<DeletionStep> steps) {
        List<String> dependencies =
                switch (stage) {
                    case "EXPORT_LEDGER" -> List.of("BLOCK_ACCESS");
                    case "CANCEL_INFLIGHT" -> List.of("EXPORT_LEDGER");
                    case "SEARCH_ALL_BUILDS", "OBJECT_ALL_VERSIONS", "DB_TEXT_AND_DERIVED" ->
                            List.of("CANCEL_INFLIGHT");
                    case "VERIFY" ->
                            List.of(
                                    "SEARCH_ALL_BUILDS",
                                    "OBJECT_ALL_VERSIONS",
                                    "DB_TEXT_AND_DERIVED");
                    case "COMPLETE" -> List.of("VERIFY");
                    default -> List.of();
                };
        return dependencies.stream()
                .allMatch(
                        d ->
                                steps.stream()
                                        .anyMatch(
                                                s ->
                                                        s.stepKey.equals(d)
                                                                && "SUCCEEDED".equals(s.status)));
    }

    public static boolean complete(List<DeletionStep> steps) {
        return STAGES.stream()
                .allMatch(
                        d ->
                                steps.stream()
                                        .anyMatch(
                                                s ->
                                                        s.stepKey.equals(d)
                                                                && "SUCCEEDED".equals(s.status)
                                                                && s.resultHash != null));
    }
}
