package com.zhuxing.cskb.ingestion.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.util.function.Supplier;

public interface IngestionIdempotency {
    record Result(String resourceType, ResourceId resourceId, int httpStatus, String summaryJson) {}

    Result execute(
            ExecutionContext context,
            String operation,
            String key,
            Object request,
            Supplier<Result> work);
}
