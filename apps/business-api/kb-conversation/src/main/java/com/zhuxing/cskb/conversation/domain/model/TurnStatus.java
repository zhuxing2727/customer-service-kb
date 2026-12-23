package com.zhuxing.cskb.conversation.domain.model;

public enum TurnStatus {
    CREATED,
    RETRIEVING,
    GENERATING,
    COMPLETED,
    REFUSED,
    CANCELLED,
    FAILED,
    FAILED_PARTIAL,
    INTERRUPTED
}
