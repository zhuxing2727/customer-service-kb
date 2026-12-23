package com.zhuxing.cskb.ingestion.domain.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.ingestion.domain.model.IngestJob;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class IngestionPolicyTest {
    @Test
    void heartbeatCannotRegressStageOrProgressOrRenewExpiredWorker() {
        var job = new IngestJob();
        job.status = "RUNNING";
        job.stage = "INDEXING";
        job.progressPercent = 80;
        job.attempt = 2;
        job.fencingToken = 7;
        job.workerId = "w1";
        var now = Instant.parse("2026-12-07T00:00:00Z");
        job.leaseExpiresAt = now.plusSeconds(60);
        assertDoesNotThrow(() -> IngestionPolicy.live(job, 2, 7, "w1", now));
        assertThrows(BusinessException.class, () -> IngestionPolicy.live(job, 1, 7, "w1", now));
        assertThrows(
                BusinessException.class,
                () -> IngestionPolicy.live(job, 2, 7, "w1", now.plusSeconds(60)));
        assertThrows(BusinessException.class, () -> IngestionPolicy.progress(job, "PARSING", 81));
        assertThrows(BusinessException.class, () -> IngestionPolicy.progress(job, "INDEXING", 79));
        assertThrows(
                BusinessException.class, () -> IngestionPolicy.progress(job, "VALIDATING", 99));
    }

    @Test
    void uploadPolicyEnforcesSizeMimeAndPathAndCompleteXor() {
        assertDoesNotThrow(() -> IngestionPolicy.upload("file.md", 20, "text/markdown"));
        assertThrows(
                BusinessException.class,
                () -> IngestionPolicy.upload("file.pdf", 20, "text/plain"));
        assertThrows(
                BusinessException.class,
                () -> IngestionPolicy.upload("../file.txt", 20, "text/plain"));
        assertThrows(
                BusinessException.class,
                () ->
                        IngestionPolicy.upload(
                                "file.txt", IngestionPolicy.MAX_BYTES + 1, "text/plain"));
        assertThrows(BusinessException.class, () -> IngestionPolicy.complete(null, false));
        assertThrows(BusinessException.class, () -> IngestionPolicy.complete("title", true));
    }
}
