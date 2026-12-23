package com.zhuxing.cskb.common.pagination;

import com.zhuxing.cskb.common.context.TenantContext;
import java.util.Objects;

/** queryFingerprint is a server-calculated SHA-256 of route, filters and sort order. */
public record CursorScope(TenantContext tenant, String queryFingerprint) {
    public CursorScope {
        Objects.requireNonNull(tenant);
        if (queryFingerprint == null || !queryFingerprint.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("INVALID_QUERY_FINGERPRINT");
    }
}
