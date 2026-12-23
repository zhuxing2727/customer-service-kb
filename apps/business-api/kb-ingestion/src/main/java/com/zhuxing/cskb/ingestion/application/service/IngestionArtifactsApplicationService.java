package com.zhuxing.cskb.ingestion.application.service;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.IngestionArtifacts;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionObjectStore;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionRebuildStore;
import com.zhuxing.cskb.ingestion.domain.model.FileUpload;
import com.zhuxing.cskb.ingestion.domain.model.IngestJob;
import com.zhuxing.cskb.ingestion.domain.repository.FileUploadRepository;
import com.zhuxing.cskb.ingestion.domain.repository.IngestJobRepository;
import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

public class IngestionArtifactsApplicationService implements IngestionArtifacts {
    private final FileUploadRepository files;
    private final IngestJobRepository jobs;
    private final IngestionObjectStore objects;
    private final IngestionJson json;
    private final Clock clock;
    private final IngestionRebuildStore rebuildStore;
    private final TransactionTemplate tx;

    public IngestionArtifactsApplicationService(
            FileUploadRepository files,
            IngestJobRepository jobs,
            IngestionObjectStore objects,
            IngestionJson json,
            Clock clock,
            IngestionRebuildStore rebuildStore,
            TransactionTemplate tx) {
        this.files = files;
        this.jobs = jobs;
        this.objects = objects;
        this.json = json;
        this.clock = clock;
        this.rebuildStore = rebuildStore;
        this.tx = tx;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String requireAttemptSource(
            ExecutionContext c,
            ResourceId job,
            ResourceId document,
            ResourceId version,
            ResourceId file,
            String type,
            int attempt,
            long fence) {
        String tenant = IngestionApplicationService.tenant(c);
        var row = jobs.lock(tenant, job.value());
        if (row == null
                || !tenant.equals(row.tenantId)
                || !document.value().equals(row.documentId)
                || !version.value().equals(row.versionId)
                || !List.of("INGEST", "REEMBED", "REINDEX").contains(type)
                || !type.equals(row.jobType)
                || row.attempt != attempt
                || row.fencingToken != fence
                || !List.of("QUEUED", "RETRY_WAIT").contains(row.status)) invalid();
        var snapshot = json.object(row.inputSnapshotJson);
        var upload = files.find(tenant, file.value());
        if (upload == null) invalid();
        upload = verified(c, new ResourceId(upload.kbId), file);
        if ((snapshot.hasNonNull("kbId") && !upload.kbId.equals(snapshot.path("kbId").asText()))
                || !upload.sha256.equals(snapshot.path("sourceSha256").asText())) invalid();
        if ("INGEST".equals(type)) {
            var source = snapshot.path("source");
            if (!upload.bucket.equals(source.path("bucket").asText())
                    || !upload.objectKey.equals(source.path("objectKey").asText())
                    || !upload.objectVersion.equals(source.path("versionId").asText())
                    || !upload.sha256.equals(source.path("sha256").asText())
                    || upload.actualSize != source.path("byteLength").asLong(-1)) invalid();
        }
        return json.write(
                json.fresh()
                        .put("bucket", upload.bucket)
                        .put("objectKey", upload.objectKey)
                        .put("versionId", upload.objectVersion)
                        .put("sha256", upload.sha256)
                        .put("byteLength", upload.actualSize)
                        .put("mediaType", upload.detectedMime)
                        .put("fileName", upload.originalName));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String requireRebuildArtifacts(
            ExecutionContext c, ResourceId version, ResourceId manifest) {
        String tenant = IngestionApplicationService.tenant(c);
        var row = jobs.succeededIngest(tenant, version.value(), manifest.value());
        if (row == null
                || !tenant.equals(row.tenantId)
                || !version.value().equals(row.versionId)
                || !"INGEST".equals(row.jobType)
                || !"SUCCEEDED".equals(row.status)) invalid();
        var input = json.object(row.inputSnapshotJson);
        var result = json.object(row.resultSummaryJson);
        if (!manifest.value().equals(input.path("manifestId").asText())
                || !manifest.value().equals(result.path("manifestId").asText())) invalid();
        var source = input.path("source");
        String[] parts = source.path("objectKey").asText().split("/");
        if (parts.length != 4 || !parts[0].equals("originals") || !parts[1].equals(tenant))
            invalid();
        var file =
                verified(c, new ResourceId(input.path("kbId").asText()), new ResourceId(parts[2]));
        if (!file.sha256.equals(input.path("sourceSha256").asText())) invalid();
        var references = input.path("rebuildArtifacts");
        if (!references.isObject()) invalid();
        String prefix =
                "artifacts/" + tenant + "/" + version.value() + "/" + manifest.value() + "/";
        for (String field :
                List.of(
                        "source",
                        "chunkArtifact",
                        "existingManifestObject",
                        "existingManifestSource")) {
            var ref = references.path(field);
            String key = ref.path("objectKey").asText();
            if (!ref.isObject()
                    || !key.startsWith(prefix)
                    || key.contains("..")
                    || !ref.path("sha256").asText().matches("[a-f0-9]{64}")
                    || !ref.path("versionId").isTextual()
                    || ref.path("versionId").asText().isBlank()
                    || ref.has("url")
                    || ref.has("expiresAt")) invalid();
        }
        if (!references
                        .path("source")
                        .path("sha256")
                        .equals(references.path("chunkArtifact").path("sha256"))
                || !references
                        .path("existingManifestObject")
                        .path("sha256")
                        .asText()
                        .equals(result.path("manifestSha256").asText())) invalid();
        return json.write(references);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean rebuildPending(ExecutionContext c, ResourceId manifest, String generation) {
        if (generation == null || !generation.matches("[A-Za-z0-9_-]{1,64}")) invalid();
        return jobs.rebuildPending(
                IngestionApplicationService.tenant(c), manifest.value(), generation);
    }

    public void materializeRebuildArtifacts(ExecutionContext c, ResourceId id) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException(
                    "ARTIFACT_MATERIALIZATION_OUTSIDE_TRANSACTION_REQUIRED");
        var row =
                tx.execute(ignored -> jobs.find(IngestionApplicationService.tenant(c), id.value()));
        requireValidator(row);
        if (!"INGEST".equals(row.jobType)) return;
        var input = json.object(row.inputSnapshotJson);
        var result = json.object(row.resultSummaryJson);
        IngestionEventPayloads.validateCompletion(row, input, result);
        String references = rebuildStore.materialize(row.inputSnapshotJson, row.resultSummaryJson);
        tx.executeWithoutResult(
                ignored -> {
                    var current = jobs.lock(row.tenantId, row.id);
                    requireValidator(current);
                    if (current.rowVersion != row.rowVersion
                            || current.attempt != row.attempt
                            || current.fencingToken != row.fencingToken
                            || !current.workerId.equals(row.workerId)) invalid();
                    var snapshot = json.object(current.inputSnapshotJson);
                    snapshot.set("rebuildArtifacts", json.object(references));
                    current.inputSnapshotJson = json.write(snapshot);
                    jobs.save(current);
                });
    }

    private void requireValidator(IngestJob row) {
        if (row == null
                || !"VALIDATING".equals(row.status)
                || row.resultSummaryJson == null
                || row.workerId == null
                || !row.workerId.startsWith("java-validator:")
                || row.leaseExpiresAt == null
                || !row.leaseExpiresAt.isAfter(clock.instant())) invalid();
    }

    public VerifiedFile requireVerified(
            ExecutionContext c, ResourceId kb, ResourceId file, String sha) {
        var row = verified(c, kb, file);
        if (sha == null || !sha.equals(row.sha256)) invalid();
        return dto(row);
    }

    public FileContent openVerified(ExecutionContext c, ResourceId kb, ResourceId file) {
        var row = verified(c, kb, file);
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("OBJECT_DOWNLOAD_OUTSIDE_TRANSACTION_REQUIRED");
        byte[] bytes =
                objects.readVerified(
                        row.bucket, row.objectKey, row.objectVersion, 20 * 1024 * 1024);
        try {
            if (bytes.length != row.actualSize
                    || !row.sha256.equals(
                            HexFormat.of()
                                    .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))))
                invalid();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        // Recheck deletion state after network I/O and before releasing any bytes.
        var current = verified(c, kb, file);
        if (current.rowVersion != row.rowVersion) invalid();
        return new FileContent(dto(row), new ByteArrayInputStream(bytes));
    }

    @Transactional
    public ValidatingSnapshot requireValidating(
            ExecutionContext c, ValidationRequest r, boolean forUpdate) {
        String tenant = IngestionApplicationService.tenant(c);
        var j =
                forUpdate
                        ? jobs.lock(tenant, r.jobId().value())
                        : jobs.find(tenant, r.jobId().value());
        if (j == null
                || !"VALIDATING".equals(j.status)
                || j.attempt != r.attempt()
                || j.fencingToken != r.fencingToken()
                || j.leaseExpiresAt == null
                || !j.leaseExpiresAt.isAfter(clock.instant())
                || j.workerId == null
                || !j.workerId.startsWith("java-validator:")
                || j.resultSummaryJson == null
                || !r.documentId().value().equals(j.documentId)
                || !r.versionId().value().equals(j.versionId)) invalid();
        var input = json.object(j.inputSnapshotJson);
        var result = json.object(j.resultSummaryJson);
        if (!r.kbId().value().equals(input.path("kbId").asText())
                || !r.manifestId().value().equals(input.path("manifestId").asText())
                || !r.manifestId().value().equals(result.path("manifestId").asText())
                || !r.manifestObjectKey()
                        .equals(result.path("manifestObject").path("objectKey").asText())
                || !r.manifestSha256().equals(result.path("manifestSha256").asText())) invalid();
        IngestionEventPayloads.validateCompletion(j, input, result);
        List<ResourceId> chunks = new ArrayList<>();
        input.path("chunkIds").forEach(n -> chunks.add(new ResourceId(n.asText())));
        List<Build> builds = new ArrayList<>();
        for (var allocation : input.path("indexBuildAllocations")) {
            var ready =
                    java.util.stream.StreamSupport.stream(
                                    result.path("readyIndexBuilds").spliterator(), false)
                            .filter(
                                    n ->
                                            n.path("indexBuildId")
                                                    .equals(allocation.path("indexBuildId")))
                            .findFirst()
                            .orElseThrow();
            builds.add(
                    new Build(
                            new ResourceId(allocation.path("indexBuildId").asText()),
                            allocation.path("generation").asText(),
                            allocation.path("embeddingSignature").asText(),
                            allocation.path("dimension").asInt(),
                            allocation.path("physicalIndexRef").asText(),
                            ready.path("indexedChunks").asInt(),
                            ready.path("checksum").asText()));
        }
        return new ValidatingSnapshot(
                input.path("sourceSha256").asText(input.path("source").path("sha256").asText()),
                input.path("parserSignature").asText(),
                input.path("chunkSignature").asText(),
                chunks,
                builds);
    }

    private FileUpload verified(ExecutionContext c, ResourceId kb, ResourceId id) {
        var row = files.find(IngestionApplicationService.tenant(c), id.value());
        if (row == null
                || !kb.value().equals(row.kbId)
                || !"VERIFIED".equals(row.status)
                || row.deletedAt != null
                || row.sha256 == null
                || !row.sha256.matches("[a-f0-9]{64}")
                || row.objectVersion == null
                || row.actualSize < 1
                || row.actualSize > 20L * 1024 * 1024
                || !row.objectKey.startsWith("originals/" + row.tenantId + "/" + row.id + "/"))
            invalid();
        return row;
    }

    private static VerifiedFile dto(FileUpload f) {
        return new VerifiedFile(
                new ResourceId(f.id),
                new ResourceId(f.kbId),
                f.originalName,
                f.detectedMime,
                f.actualSize,
                f.sha256);
    }

    private static void invalid() {
        throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
    }
}
