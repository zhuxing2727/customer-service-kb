package com.zhuxing.cskb.knowledge.domain.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.knowledge.domain.model.KbRole;
import org.junit.jupiter.api.Test;

class LastOwnerPolicyTest {
    private final LastOwnerPolicy policy = new LastOwnerPolicy();

    @Test
    void finalOwnerCannotBeDemoted() {
        assertFalse(policy.allowsChange(KbRole.OWNER, KbRole.EDITOR, 1));
        assertFalse(policy.allowsChange(KbRole.OWNER, KbRole.VIEWER, 1));
    }

    @Test
    void ownerCanBeDemotedWhenAnotherActiveOwnerRemains() {
        assertTrue(policy.allowsChange(KbRole.OWNER, KbRole.EDITOR, 2));
        assertTrue(policy.allowsChange(KbRole.OWNER, KbRole.VIEWER, 2));
    }

    @Test
    void promotionAndNonOwnerChangesDoNotReduceOwnerCount() {
        assertTrue(policy.allowsChange(KbRole.EDITOR, KbRole.OWNER, 1));
        assertTrue(policy.allowsChange(KbRole.VIEWER, KbRole.EDITOR, 1));
        assertTrue(policy.allowsChange(KbRole.OWNER, KbRole.OWNER, 1));
    }
}
