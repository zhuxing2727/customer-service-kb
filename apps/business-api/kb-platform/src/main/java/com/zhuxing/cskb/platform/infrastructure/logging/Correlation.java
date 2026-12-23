package com.zhuxing.cskb.platform.infrastructure.logging;

import com.zhuxing.cskb.common.context.RequestContext;
import java.util.UUID;

public final class Correlation {
    private Correlation() {}

    private static String hex() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static RequestContext create(
            RequestContext.Origin origin, String requestId, String traceparent) {
        String id =
                requestId != null && requestId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
                        ? requestId
                        : UUID.randomUUID().toString();
        String trace = hex();
        if (traceparent != null
                && traceparent.matches("00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}")
                && !traceparent.substring(3, 35).equals("0".repeat(32))
                && !traceparent.substring(36, 52).equals("0".repeat(16)))
            trace = traceparent.substring(3, 35);
        return new RequestContext(id, trace, hex().substring(0, 16), origin);
    }
}
