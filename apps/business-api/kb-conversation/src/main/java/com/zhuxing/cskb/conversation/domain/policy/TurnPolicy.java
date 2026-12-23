package com.zhuxing.cskb.conversation.domain.policy;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.conversation.domain.model.TurnStatus;
import java.util.EnumSet;

public final class TurnPolicy {
    private static final EnumSet<TurnStatus> TERMINAL =
            EnumSet.of(
                    TurnStatus.COMPLETED,
                    TurnStatus.REFUSED,
                    TurnStatus.CANCELLED,
                    TurnStatus.FAILED,
                    TurnStatus.FAILED_PARTIAL,
                    TurnStatus.INTERRUPTED);

    private TurnPolicy() {}

    public static boolean terminal(TurnStatus status) {
        return TERMINAL.contains(status);
    }

    public static void requireTransition(TurnStatus from, TurnStatus to) {
        if (terminal(from)
                || (to == TurnStatus.GENERATING && from != TurnStatus.RETRIEVING)
                || (to == TurnStatus.RETRIEVING && from != TurnStatus.CREATED)
                || (to == TurnStatus.COMPLETED && from != TurnStatus.GENERATING)
                || to == TurnStatus.CREATED) {
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        }
    }
}
