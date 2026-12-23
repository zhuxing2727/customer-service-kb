package com.zhuxing.cskb.ingestion.application.gateway;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.Instant;
import java.util.List;

/** Adapters use knowledge/conversation API for owned data; no unverified Worker ACK is proof. */
public interface DeletionEffects {
    record Scope(String snapshotJson, List<String> documentIds) {
        public Scope {
            documentIds = List.copyOf(documentIds);
        }
    }

    record Receipt(String ledgerKey, Instant confirmedAt, long highWatermark) {}

    record Verification(String sha256, boolean allOnlineCopiesAbsent, boolean oldWritersExpired) {}

    /** Tenant -> KB -> member locks; immediately block reads, clear publication, bump epochs. */
    Scope blockAndSnapshot(
            ExecutionContext context,
            String resourceType,
            ResourceId resourceId,
            long expectedRowVersion,
            String confirmName,
            ResourceId requestId);

    void authorizeStatus(ExecutionContext context, String scopeSnapshotJson);

    Receipt exportImmutableLedger(
            ExecutionContext context, ResourceId requestId, String scopeSnapshotJson);

    void cancelInflight(ExecutionContext context, String scopeSnapshotJson);

    void sweepSearchAllBuilds(ExecutionContext context, String scopeSnapshotJson);

    void sweepObjectAllVersions(ExecutionContext context, String scopeSnapshotJson);

    void maskDatabaseTextAndDerived(ExecutionContext context, String scopeSnapshotJson);

    Verification finalSweepAndVerify(ExecutionContext context, String scopeSnapshotJson);

    /** Metadata-only tombstones. Foreign key referenced rows must not be hard deleted. */
    void markDeleted(ExecutionContext context, String scopeSnapshotJson);

    /** Verifies external high watermark and pending intents through cutoff before replay/open. */
    void replayLatestLedger(ExecutionContext context, Instant cutoff);

    void purgeUnconfirmedUpload(ExecutionContext context, String bucket, String objectKey);
}
