package com.zhuxing.cskb.ingestion.application.gateway;

/** Materializes bounded immutable chunk references; implementations verify actual object bytes. */
public interface IngestionRebuildStore {
    String materialize(String inputSnapshotJson, String resultSummaryJson);
}
