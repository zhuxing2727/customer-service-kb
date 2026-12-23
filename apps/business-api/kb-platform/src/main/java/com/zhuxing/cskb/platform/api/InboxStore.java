package com.zhuxing.cskb.platform.api;

import com.zhuxing.cskb.common.context.ExecutionContext;

public interface InboxStore {
    /** Returns false for an already committed identical delivery. The callback is transactional. */
    boolean consume(ExecutionContext context, String consumer, String envelopeJson, Runnable work);
}
