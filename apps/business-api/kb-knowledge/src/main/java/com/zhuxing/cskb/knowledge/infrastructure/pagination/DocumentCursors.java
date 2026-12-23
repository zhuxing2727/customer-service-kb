package com.zhuxing.cskb.knowledge.infrastructure.pagination;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.pagination.CursorPosition;
import com.zhuxing.cskb.common.pagination.CursorScope;
import com.zhuxing.cskb.common.pagination.CursorWindow;
import com.zhuxing.cskb.knowledge.application.gateway.DocumentCursorGateway;
import com.zhuxing.cskb.platform.api.CursorCodec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class DocumentCursors implements DocumentCursorGateway {
    private final CursorCodec cursors;

    public DocumentCursors(CursorCodec cursors) {
        this.cursors = cursors;
    }

    @Override
    public Window open(
            ResourceId tenantId,
            ResourceId memberId,
            String query,
            String token,
            CursorPosition upper) {
        if (token == null) return upper == null ? null : new Window(null, upper);
        var window = cursors.decode(scope(tenantId, memberId, query), token);
        return new Window(window.after(), window.upperBound());
    }

    @Override
    public String next(
            ResourceId tenantId,
            ResourceId memberId,
            String query,
            CursorPosition after,
            CursorPosition upper) {
        return cursors.encode(scope(tenantId, memberId, query), new CursorWindow(after, upper));
    }

    private CursorScope scope(ResourceId tenantId, ResourceId memberId, String query) {
        try {
            String hash =
                    HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256")
                                            .digest(query.getBytes(StandardCharsets.UTF_8)));
            return new CursorScope(new TenantContext(tenantId, memberId), hash);
        } catch (java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
