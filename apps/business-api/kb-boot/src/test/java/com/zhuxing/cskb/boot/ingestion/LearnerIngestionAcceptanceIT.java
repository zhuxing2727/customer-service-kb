package com.zhuxing.cskb.boot.ingestion;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Timestamp;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Explicit learner suite, excluded by default Surefire naming. The current H4 placeholder MUST fail
 * positives.
 */
class LearnerIngestionAcceptanceIT extends IngestionMySqlFixture {
    @Test
    void liveCurrentAttemptFenceAndWorkerTransitionsExactlyOnceToValidating() {
        assertEquals(
                1,
                accept(2, 7, "ingestion-it-worker", now),
                "H4 pending: live completion must affect exactly one row");
        try (var scope = context("1000")) {
            var accepted = jobs.find("1000", jobId);
            assertEquals("VALIDATING", accepted.status);
            assertEquals("VALIDATING", accepted.stage);
            assertEquals(2, accepted.rowVersion);
        }
        assertEquals(
                0,
                accept(2, 7, "ingestion-it-worker", now),
                "completion replay must not renew or reapply the transition");
    }

    @Test
    void staleAttemptFenceWorkerAndExpiredLeaseCannotTransition() {
        assertEquals(0, accept(1, 7, "ingestion-it-worker", now));
        assertEquals(0, accept(2, 6, "ingestion-it-worker", now));
        assertEquals(0, accept(2, 7, "different-worker", now));
        assertEquals(0, accept(2, 7, "ingestion-it-worker", now.plusSeconds(60)));
        assertEquals(0, accept(2, 7, "ingestion-it-worker", now.plusSeconds(61)));
        try (var scope = context("1000")) {
            assertEquals("RUNNING", jobs.find("1000", jobId).status);
        }
    }

    @Test
    void cancellationAndDeletionFenceInvalidateAnOtherwiseLiveCompletion() {
        jdbc.update(
                "UPDATE ingest_jobs SET status='CANCELLED',fencing_token=8 WHERE tenant_id=1000 AND"
                        + " id=?",
                jobId);
        assertEquals(0, accept(2, 7, "ingestion-it-worker", now));
        assertEquals(0, accept(2, 8, "ingestion-it-worker", now));
        jdbc.update(
                "UPDATE ingest_jobs SET status='RUNNING',fencing_token=7,lease_expires_at=? WHERE"
                        + " tenant_id=1000 AND id=?",
                Timestamp.from(now.plusSeconds(60)),
                jobId);
        try (var scope = context("1000")) {
            tx.executeWithoutResult(
                    ignored -> {
                        jdbc.update(
                                "UPDATE documents SET state='DELETING' WHERE tenant_id=1000 AND"
                                        + " id=?",
                                documentId);
                        jobs.cancelDocuments("1000", List.of(documentId));
                    });
        }
        assertEquals(0, accept(2, 7, "ingestion-it-worker", now));
        assertEquals(0, accept(2, 8, "ingestion-it-worker", now));
        try (var scope = context("1000")) {
            assertEquals("CANCEL_REQUESTED", jobs.find("1000", jobId).status);
        }
    }

    @Test
    void anotherTenantCannotAcceptTheJob() {
        try (var scope = context("1001")) {
            int changed =
                    java.util.Objects.requireNonNull(
                            tx.execute(
                                    ignored ->
                                            mapper.acceptCompletionFence(
                                                    "1001",
                                                    jobId,
                                                    2,
                                                    7,
                                                    "ingestion-it-worker",
                                                    now)));
            assertEquals(0, changed);
        }
    }
}
