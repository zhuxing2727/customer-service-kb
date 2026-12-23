package com.zhuxing.cskb.conversation.domain.model;

import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

public final class ConversationModels {
    private ConversationModels() {}

    public record Session(
            ResourceId id,
            ResourceId tenantId,
            ResourceId ownerMemberId,
            String title,
            List<ResourceId> kbIds,
            ResourceId activeTurnId,
            long lastSequenceNo,
            long rowVersion,
            String status,
            Instant createdAt) {}

    public record Turn(
            ResourceId id,
            ResourceId tenantId,
            ResourceId sessionId,
            ResourceId requestedBy,
            int turnNo,
            String key,
            String requestHash,
            TurnStatus status,
            String failureCode,
            String generation,
            long authzEpoch,
            Instant startedAt,
            Instant updatedAt,
            String evidenceSnapshotJson) {}

    public record Message(
            ResourceId id,
            ResourceId tenantId,
            ResourceId sessionId,
            ResourceId turnId,
            String role,
            long sequenceNo,
            String content,
            String contentStatus,
            Instant createdAt) {}

    public record Location(
            Integer pageStart, Integer pageEnd, String headingPath, int charStart, int charEnd) {}

    public record Source(
            ResourceId kbId,
            ResourceId documentId,
            ResourceId versionId,
            ResourceId manifestId,
            ResourceId chunkId,
            ResourceId indexBuildId,
            String generation,
            String contentHash,
            long authzEpoch,
            String content,
            String title,
            Location location,
            int tokenCount,
            String state) {}

    public record Citation(int number, Source source) {}

    public record Feedback(
            ResourceId messageId, String rating, String reasonCode, String comment) {}

    public record TurnCreation(
            Turn turn,
            ResourceId modelProfileId,
            String promptVersion,
            String currency,
            java.math.BigDecimal reservedCost,
            String traceId,
            ResourceId retryOfTurnId) {}
}
