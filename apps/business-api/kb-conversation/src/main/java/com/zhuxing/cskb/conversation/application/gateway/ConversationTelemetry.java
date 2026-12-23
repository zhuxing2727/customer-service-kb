package com.zhuxing.cskb.conversation.application.gateway;

/** Bounded turn observations without tenant, member, turn identifiers or content. */
@FunctionalInterface
public interface ConversationTelemetry {
    enum Outcome {
        SUCCESS,
        FAILURE,
        REFUSED,
        CANCELLED,
        INTERRUPT
    }

    /**
     * Called once by the terminal CAS winner after its transaction commits. REFUSED is a valid
     * successful refusal; INTERRUPT is a service failure; CANCELLED is excluded from the turn SLI.
     * Answerable and first-effective counters apply only to SUCCESS. The first effective output is
     * a nonblank answer delta accepted by the client sink within five seconds of turn creation.
     */
    void terminalCommitted(
            Outcome outcome, boolean successfulAnswerable, boolean firstEffectiveWithin5s);
}
