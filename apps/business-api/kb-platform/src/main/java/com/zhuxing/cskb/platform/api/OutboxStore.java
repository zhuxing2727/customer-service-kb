package com.zhuxing.cskb.platform.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.util.Map;

public interface OutboxStore {
    /** Joins the caller's current database transaction; never publishes before commit. */
    String append(
            ExecutionContext context,
            String eventType,
            String aggregateType,
            ResourceId aggregateId,
            Map<String, Object> payload);
}
