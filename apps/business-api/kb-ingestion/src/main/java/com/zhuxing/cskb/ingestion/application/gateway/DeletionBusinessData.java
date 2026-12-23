package com.zhuxing.cskb.ingestion.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;

/** Boot composes actual knowledge.api and conversation.api adapters, never their repositories. */
public interface DeletionBusinessData {
    String blockAndSnapshot(
            ExecutionContext context,
            String resourceType,
            ResourceId resourceId,
            long expectedRowVersion,
            String confirmName,
            ResourceId requestId);

    void authorize(ExecutionContext context, String snapshotJson);

    void cancel(ExecutionContext context, String snapshotJson);

    void mask(ExecutionContext context, String snapshotJson);

    boolean absent(ExecutionContext context, String snapshotJson);

    void markDeleted(ExecutionContext context, String snapshotJson);

    void replayBlock(ExecutionContext context, String snapshotJson);
}
