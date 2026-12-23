package com.zhuxing.cskb.conversation.api;

import com.zhuxing.cskb.common.id.ResourceId;

/** Authoritative content issued by knowledge, never a search snippet. */
public record ConversationSource(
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
        ConversationApi.Location location,
        int tokenCount) {}
