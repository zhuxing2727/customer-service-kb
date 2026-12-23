package com.zhuxing.cskb.conversation.api;

import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

public final class StreamEvents {
    private StreamEvents() {}

    public record Meta(
            ResourceId turnId, ResourceId sessionId, String requestId, Instant startedAt) {}

    public record Status(String stage, String message) {}

    public record Delta(int seq, String text) {}

    public record Citation(
            int citationNo, String title, String location, String citationEndpoint) {}

    public record Refusal(String reasonCode, String text, List<String> suggestedQuestions) {}

    public record Error(
            String code,
            String safeMessage,
            boolean retryable,
            boolean persisted,
            ResourceId turnId) {}

    public record Done(
            ResourceId turnId,
            String status,
            ResourceId messageId,
            int citationCount,
            boolean persisted) {}
}
