package com.zhuxing.cskb.conversation.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.math.BigDecimal;

public interface ConversationExecutionGateway {
    record Plan(
            ResourceId modelProfileId,
            int profileRevision,
            String chatProfileSignature,
            String promptVersion,
            int maxTokens,
            BigDecimal reservedCost,
            String currency) {}

    /** No reservation or dispatch; resolves a currently permitted profile. */
    Plan plan(ExecutionContext context);

    /**
     * Joins start transaction, creates stable callId, budget reservations and ENV/TENANT/MEMBER
     * slots.
     */
    void reserve(ExecutionContext context, ResourceId turnId, Plan plan);

    /**
     * Requires RESERVED and valid ownership. Python owns the single committed dispatch CAS before
     * provider I/O.
     */
    String prepareDispatch(ExecutionContext context, ResourceId turnId);

    Plan pinnedPlan(ExecutionContext context, ResourceId turnId);

    /** Checks and renews token leases, ownership, active member and deadline. */
    void checkAndRenew(ExecutionContext context, ResourceId turnId);

    interface Watch extends AutoCloseable {
        @Override
        void close();
    }

    Watch watch(ExecutionContext context, ResourceId turnId, Runnable verify, Runnable lost);

    /** Joins terminal transaction; UNKNOWN remains charged/reserved for reconciliation. */
    void settle(ExecutionContext context, ResourceId turnId, AiGenerationGateway.Usage usage);

    void releaseUndispatched(ExecutionContext context, ResourceId turnId);

    /** Token-CAS release, only invoked when the H7 predicate has been completed. */
    void releaseLease(ExecutionContext context, ResourceId turnId);
}
