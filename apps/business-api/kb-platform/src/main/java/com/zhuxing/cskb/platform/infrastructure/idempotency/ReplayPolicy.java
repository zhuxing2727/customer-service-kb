package com.zhuxing.cskb.platform.infrastructure.idempotency;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;

public final class ReplayPolicy {
    public void requireMatchingRequest(String storedHash, String incomingHash) {
        if (storedHash.equals(incomingHash)) return;
        // H3: learner supplies the required conflict response; unresolved requests fail closed.
        throw new BusinessException(ErrorCode.IDEMPOTENCY_CONFLICT);
    }
}
