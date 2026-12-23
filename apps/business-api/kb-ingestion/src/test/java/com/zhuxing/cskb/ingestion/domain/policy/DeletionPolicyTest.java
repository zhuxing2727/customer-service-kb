package com.zhuxing.cskb.ingestion.domain.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.ingestion.domain.model.DeletionStep;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

class DeletionPolicyTest {
    @Test
    void externalLedgerAndEveryCopyBarrierMustPrecedeCompletion() {
        var steps = new ArrayList<DeletionStep>();
        for (String name : DeletionPolicy.STAGES) {
            var step = new DeletionStep();
            step.stepKey = name;
            step.status = "PENDING";
            steps.add(step);
        }
        assertFalse(DeletionPolicy.ready("CANCEL_INFLIGHT", steps));
        steps.get(0).status = "SUCCEEDED";
        assertTrue(DeletionPolicy.ready("EXPORT_LEDGER", steps));
        assertFalse(DeletionPolicy.ready("SEARCH_ALL_BUILDS", steps));
        for (var step : steps) {
            step.status = "SUCCEEDED";
            step.resultHash = "a".repeat(64);
        }
        assertTrue(DeletionPolicy.complete(steps));
        steps.get(4).status = "FAILED";
        assertFalse(DeletionPolicy.ready("VERIFY", steps));
        assertFalse(DeletionPolicy.complete(steps));
        steps.get(4).status = "SUCCEEDED";
        steps.get(1).resultHash = null;
        assertFalse(DeletionPolicy.complete(steps));
    }
}
