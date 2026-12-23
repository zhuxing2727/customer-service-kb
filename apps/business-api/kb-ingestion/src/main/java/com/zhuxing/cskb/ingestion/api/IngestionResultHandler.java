package com.zhuxing.cskb.ingestion.api;

import com.zhuxing.cskb.common.context.ExecutionContext;

/** Caller wraps the complete envelope with platform InboxStore.consume in one transaction. */
public interface IngestionResultHandler {
    void acceptResult(ExecutionContext context, String envelopeJson);

    int validateDue(ExecutionContext context, int limit);

    void validate(ExecutionContext context, com.zhuxing.cskb.common.id.ResourceId jobId);
}
