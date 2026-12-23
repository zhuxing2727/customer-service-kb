package com.zhuxing.cskb.ingestion.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;

public interface IngestionOutbox {
    /** Joins current transaction. Platform generates UUID and complete schema-v1 envelope. */
    String append(
            ExecutionContext context, String eventType, ResourceId aggregateId, String payloadJson);
}
