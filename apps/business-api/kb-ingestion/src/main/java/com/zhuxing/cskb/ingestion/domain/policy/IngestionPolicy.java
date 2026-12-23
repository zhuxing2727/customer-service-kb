package com.zhuxing.cskb.ingestion.domain.policy;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.ingestion.domain.model.IngestJob;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class IngestionPolicy {
    public static final long MAX_BYTES = 20L * 1024 * 1024;
    public static final List<String> STAGES =
            List.of(
                    "QUEUED",
                    "DOWNLOADING",
                    "VALIDATING_FILE",
                    "PARSING",
                    "CHUNKING",
                    "EMBEDDING",
                    "INDEXING",
                    "VALIDATING",
                    "COMPLETE");
    private static final Map<String, String> MIME =
            Map.of(
                    "pdf",
                    "application/pdf",
                    "txt",
                    "text/plain",
                    "md",
                    "text/markdown",
                    "docx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
    private static final Set<String> TERMINAL =
            Set.of("SUCCEEDED", "FAILED", "CANCELLED", "SUPERSEDED");

    private IngestionPolicy() {}

    public static void upload(String filename, long size, String mime) {
        if (filename == null
                || filename.isBlank()
                || filename.length() > 255
                || filename.contains("/")
                || filename.contains("\\")
                || filename.chars().anyMatch(c -> c < 32)) fail(ErrorCode.VALIDATION_ERROR);
        if (size > MAX_BYTES) fail(ErrorCode.FILE_TOO_LARGE);
        if (size < 1) fail(ErrorCode.VALIDATION_ERROR);
        int dot = filename.lastIndexOf('.');
        String extension = dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!MIME.containsKey(extension) || !MIME.get(extension).equals(mime))
            fail(ErrorCode.UNSUPPORTED_FILE);
    }

    public static void complete(String title, boolean hasDocument) {
        if ((title != null) == hasDocument
                || (title != null && (title.isBlank() || title.length() > 255)))
            fail(ErrorCode.VALIDATION_ERROR);
    }

    public static boolean terminal(IngestJob job) {
        return TERMINAL.contains(job.status);
    }

    public static boolean retryable(IngestJob job) {
        return "FAILED".equals(job.status)
                && job.attempt < job.maxAttempts
                && Set.of(
                                "LEASE_EXPIRED",
                                "DEPENDENCY_UNAVAILABLE",
                                "MODEL_TIMEOUT",
                                "SEARCH_UPSTREAM_ERROR")
                        .contains(job.errorCode == null ? "" : job.errorCode);
    }

    public static void live(IngestJob job, int attempt, long fence, String worker, Instant now) {
        if (!"RUNNING".equals(job.status)
                || job.attempt != attempt
                || job.fencingToken != fence
                || job.leaseExpiresAt == null
                || !job.leaseExpiresAt.isAfter(now)
                || (worker != null && !worker.equals(job.workerId)))
            fail(ErrorCode.VERSION_CONFLICT);
    }

    public static void progress(IngestJob job, String stage, int progress) {
        int current = STAGES.indexOf(job.stage);
        int next = STAGES.indexOf(stage);
        if (next < 0
                || next >= STAGES.indexOf("VALIDATING")
                || next < current
                || progress < job.progressPercent
                || progress < 0
                || progress > 99) fail(ErrorCode.VALIDATION_ERROR);
    }

    public static void boundedCount(int count) {
        if (count < 0 || count > 2000) fail(ErrorCode.VALIDATION_ERROR);
    }

    public static void worker(String worker) {
        if (worker == null || !worker.matches("[A-Za-z0-9._:-]{1,128}"))
            fail(ErrorCode.VALIDATION_ERROR);
    }

    public static void key(String key) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{8,128}")) fail(ErrorCode.VALIDATION_ERROR);
    }

    private static void fail(ErrorCode code) {
        throw new BusinessException(code);
    }
}
