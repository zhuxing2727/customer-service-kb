package com.zhuxing.cskb.common.pagination;

import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.Objects;

/** Seek only on immutable created_at,id, with id as the deterministic tie breaker. */
public record CursorPosition(Instant createdAt, ResourceId id) {
    public CursorPosition {
        Objects.requireNonNull(createdAt);
        Objects.requireNonNull(id);
        if (createdAt.getNano() % 1_000_000 != 0)
            throw new IllegalArgumentException("CURSOR_REQUIRES_MILLISECONDS");
    }
}
