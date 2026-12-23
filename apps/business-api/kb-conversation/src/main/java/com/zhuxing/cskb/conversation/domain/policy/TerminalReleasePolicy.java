package com.zhuxing.cskb.conversation.domain.policy;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.domain.model.TurnStatus;

public final class TerminalReleasePolicy {
    /** Only the terminal turn that still owns the active slot and lease may release it. */
    public boolean mayRelease(
            TurnStatus status,
            ResourceId activeTurnId,
            ResourceId completedTurnId,
            boolean ownsCurrentLease) {
        return TurnPolicy.terminal(status)
                && ownsCurrentLease
                && completedTurnId != null
                && completedTurnId.equals(activeTurnId);
    }
}
