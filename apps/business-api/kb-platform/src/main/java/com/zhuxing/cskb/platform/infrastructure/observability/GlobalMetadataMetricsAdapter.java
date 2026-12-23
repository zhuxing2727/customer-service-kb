package com.zhuxing.cskb.platform.infrastructure.observability;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.sql.DataSource;

/** Named global metadata-only JDBC exception: fixed aggregate SELECT, no tenant rows or body. */
public final class GlobalMetadataMetricsAdapter {
    public static final String SQL =
            """
SELECT
  (SELECT COALESCE(GREATEST(TIMESTAMPDIFF(MICROSECOND, MIN(created_at), UTC_TIMESTAMP(3)) / 1000000.0, 0), 0)
     FROM outbox_events WHERE status = 'PENDING') AS outbox_age,
  (SELECT COALESCE(GREATEST(TIMESTAMPDIFF(MICROSECOND, MIN(created_at), UTC_TIMESTAMP(3)) / 1000000.0, 0), 0)
     FROM ingest_jobs WHERE status IN ('QUEUED','RETRY_WAIT')) AS queue_age,
  (SELECT COALESCE(GREATEST(TIMESTAMPDIFF(MICROSECOND, MIN(COALESCE(dispatch_started_at, created_at)), UTC_TIMESTAMP(3)) / 1000000.0, 0), 0)
     FROM model_call_reservations WHERE state = 'UNKNOWN') AS unknown_age,
  (SELECT COUNT(*) FROM model_call_reservations WHERE state = 'UNKNOWN' AND purpose = 'CHAT') AS unknown_chat,
  (SELECT COUNT(*) FROM model_call_reservations WHERE state = 'UNKNOWN' AND purpose IN ('QUERY_EMBEDDING','DOCUMENT_EMBEDDING')) AS unknown_embedding,
  (SELECT COUNT(*) FROM model_call_reservations WHERE state = 'UNKNOWN' AND purpose = 'RERANK') AS unknown_rerank,
  (SELECT COUNT(*) FROM model_call_reservations WHERE state = 'UNKNOWN' AND purpose = 'REWRITE') AS unknown_rewrite,
  (SELECT COUNT(*) FROM concurrency_leases WHERE expires_at <= UTC_TIMESTAMP(3)) AS expired_slots,
  (SELECT COALESCE(GREATEST(TIMESTAMPDIFF(MICROSECOND, MIN(created_at), UTC_TIMESTAMP(3)) / 1000000.0, 0), 0)
     FROM deletion_requests WHERE external_ledger_confirmed_at IS NULL) AS ledger_lag,
  (SELECT COUNT(*) FROM deletion_requests WHERE external_ledger_confirmed_at IS NULL) AS ledger_unconfirmed,
  (SELECT COALESCE(GREATEST(TIMESTAMPDIFF(MICROSECOND, MIN(created_at), UTC_TIMESTAMP(3)) / 1000000.0, 0), 0)
     FROM deletion_requests WHERE status <> 'COMPLETED') AS deletion_age,
  (SELECT COUNT(*) FROM deletion_requests
     WHERE status <> 'COMPLETED'
       AND COALESCE(deadline_at, TIMESTAMPADD(HOUR, 24, created_at)) < UTC_TIMESTAMP(3)) AS deletion_overdue,
  (SELECT COUNT(*) FROM index_builds b
     WHERE b.status = 'ACTIVE' AND NOT EXISTS (
       SELECT 1 FROM document_manifests m
       JOIN document_versions v ON v.tenant_id = m.tenant_id AND v.id = m.version_id
       JOIN documents d ON d.tenant_id = v.tenant_id AND d.id = v.document_id
       WHERE m.tenant_id = b.tenant_id AND m.id = b.manifest_id
         AND v.active_manifest_id = m.id
         AND v.processing_status = 'INDEX_READY'
         AND d.state NOT IN ('DELETING','DELETED')
     )) AS orphan_builds
""";

    private static final String[] FIELDS = {
        "outbox_age",
        "queue_age",
        "unknown_age",
        "unknown_chat",
        "unknown_embedding",
        "unknown_rerank",
        "unknown_rewrite",
        "expired_slots",
        "ledger_lag",
        "ledger_unconfirmed",
        "deletion_age",
        "deletion_overdue",
        "orphan_builds"
    };
    private final DataSource source;

    public GlobalMetadataMetricsAdapter(DataSource source) {
        this.source = source;
    }

    public Map<String, Double> read() throws SQLException {
        try (var connection = source.getConnection()) {
            connection.setReadOnly(true);
            try (var statement = connection.prepareStatement(SQL)) {
                statement.setQueryTimeout(2);
                statement.setMaxRows(1);
                try (var result = statement.executeQuery()) {
                    if (!result.next()) {
                        throw new SQLException("METADATA_METRICS_ROW_MISSING");
                    }
                    var values = new LinkedHashMap<String, Double>();
                    for (String field : FIELDS) {
                        double value = result.getDouble(field);
                        if (result.wasNull() || !Double.isFinite(value) || value < 0) {
                            throw new SQLException("METADATA_METRICS_VALUE_INVALID");
                        }
                        values.put(field, value);
                    }
                    return Map.copyOf(values);
                }
            }
        }
    }
}
