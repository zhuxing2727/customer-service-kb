package com.zhuxing.cskb.conversation.domain.model;

import com.zhuxing.cskb.common.id.ResourceId;

public record TurnExecution(
        ResourceId modelProfileId,
        int profileRevision,
        String chatProfileSignature,
        String promptVersion,
        int maxTokens,
        String currency,
        String callId,
        String leaseToken) {}
