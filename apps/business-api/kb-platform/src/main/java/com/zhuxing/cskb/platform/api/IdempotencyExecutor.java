package com.zhuxing.cskb.platform.api;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.util.function.Supplier;

/** Owns the transaction containing the durable mapping and the business change. */
public interface IdempotencyExecutor {
    Result execute(
            ExecutionContext context,
            String operation,
            String key,
            Object request,
            Supplier<Result> work);

    record Result(String resourceType, ResourceId resourceId, int httpStatus, String summaryJson) {}
}
