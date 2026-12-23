package com.zhuxing.cskb.ingestion.application.gateway;

import java.time.Instant;
import java.util.List;

public interface DeletionLedger {
    record Receipt(String key, Instant confirmedAt, long highWatermark, String sha256) {}

    record Replay(
            long highWatermark,
            Instant coveredThrough,
            boolean pendingIntentsIncluded,
            List<String> snapshots) {
        public Replay {
            snapshots = List.copyOf(snapshots);
        }
    }

    Receipt appendAndVerify(String tenantId, String requestId, String snapshotJson);

    Replay latestVerified(String tenantId, Instant cutoff);
}
