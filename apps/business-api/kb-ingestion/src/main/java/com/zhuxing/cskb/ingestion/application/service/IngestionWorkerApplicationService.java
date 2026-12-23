package com.zhuxing.cskb.ingestion.application.service;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.IngestionWorkerControl;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionKnowledge;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionObjectStore;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionOutbox;
import com.zhuxing.cskb.ingestion.domain.model.IngestJob;
import com.zhuxing.cskb.ingestion.domain.policy.IngestionPolicy;
import com.zhuxing.cskb.ingestion.domain.repository.IngestJobRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.transaction.annotation.Transactional;

public class IngestionWorkerApplicationService implements IngestionWorkerControl {
    private final IngestionObjectStore storage;
    private final IngestJobRepository jobs;
    private final IngestionKnowledge knowledge;
    private final IngestionOutbox outbox;
    private final IdGenerator ids;
    private final Clock clock;
    private final IngestionJson json;

    public IngestionWorkerApplicationService(
            IngestJobRepository jobs,
            IngestionKnowledge knowledge,
            IngestionOutbox outbox,
            IdGenerator ids,
            Clock clock,
            IngestionJson json,
            IngestionObjectStore storage) {
        this.jobs = jobs;
        this.knowledge = knowledge;
        this.outbox = outbox;
        this.ids = ids;
        this.clock = clock;
        this.json = json;
        this.storage = storage;
    }

    @Transactional
    public ClaimResult claim(ExecutionContext context, ResourceId jobId, Claim command) {
        IngestionPolicy.worker(command.workerId());
        var j = locked(context, jobId);
        String disposition;
        if (IngestionPolicy.terminal(j) || "CANCEL_REQUESTED".equals(j.status))
            disposition = "TERMINAL";
        else if (j.attempt != command.attempt() || j.fencingToken != command.fencingToken())
            disposition = "STALE";
        else if ("RUNNING".equals(j.status)
                || "VALIDATING".equals(j.status)
                || "RETRY_WAIT".equals(j.status)) disposition = "ALREADY_RUNNING";
        else if (!"QUEUED".equals(j.status)) disposition = "STALE";
        else {
            j.status = "RUNNING";
            j.stage = "DOWNLOADING";
            j.workerId = command.workerId();
            j.leaseExpiresAt = clock.instant().plusSeconds(60);
            j.startedAt = clock.instant();
            jobs.save(j);
            disposition = "CLAIMED";
        }
        String message =
                switch (disposition) {
                    case "CLAIMED" -> "ACK_AFTER_RESULT_CONFIRM";
                    case "ALREADY_RUNNING" -> "ACK_DUPLICATE_WITH_RESCUE_SCAN";
                    case "TERMINAL" -> "ACK_TERMINAL";
                    default -> "ACK_STALE";
                };
        return new ClaimResult(
                jobId,
                disposition,
                message,
                j.attempt,
                j.fencingToken,
                j.leaseExpiresAt,
                "CANCEL_REQUESTED".equals(j.status) || "CANCELLED".equals(j.status),
                IngestionPolicy.terminal(j) ? j.status : null,
                "CLAIMED".equals(disposition) ? assignment(j) : null);
    }

    @Transactional
    public HeartbeatResult heartbeat(
            ExecutionContext context, ResourceId jobId, Heartbeat command) {
        IngestionPolicy.worker(command.workerId());
        var j = locked(context, jobId);
        IngestionPolicy.live(
                j, command.attempt(), command.fencingToken(), command.workerId(), clock.instant());
        IngestionPolicy.progress(j, command.stage(), command.progress());
        j.stage = command.stage();
        j.progressPercent = command.progress();
        j.leaseExpiresAt = clock.instant().plusSeconds(60);
        jobs.save(j);
        return new HeartbeatResult(
                jobId, j.attempt, j.fencingToken, j.leaseExpiresAt, false, j.stage);
    }

    @Transactional
    public ChunkAllocation allocate(ExecutionContext context, ResourceId jobId, Allocate command) {
        IngestionPolicy.boundedCount(command.chunkCount());
        var j = locked(context, jobId);
        IngestionPolicy.live(j, command.attempt(), command.fencingToken(), null, clock.instant());
        var snapshot = json.object(j.inputSnapshotJson);
        var prior = snapshot.path("chunkIds");
        List<ResourceId> allocated = new ArrayList<>();
        if (prior.isArray()) {
            if (prior.size() != command.chunkCount())
                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
            prior.forEach(n -> allocated.add(new ResourceId(n.asText())));
        } else {
            if (!"INGEST".equals(j.jobType)) {
                if (j.manifestId == null) throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                allocated.addAll(knowledge.existingChunkIds(context, new ResourceId(j.manifestId)));
                if (allocated.size() != command.chunkCount())
                    throw new BusinessException(ErrorCode.VERSION_CONFLICT);
            } else {
                for (int i = 0; i < command.chunkCount(); i++) allocated.add(ids.next());
            }
            var array = snapshot.putArray("chunkIds");
            allocated.forEach(id -> array.add(id.value()));
            j.inputSnapshotJson = json.write(snapshot);
            jobs.save(j);
        }
        return new ChunkAllocation(jobId, j.attempt, j.fencingToken, List.copyOf(allocated));
    }

    @Transactional
    public void complete(ExecutionContext context, ResourceId jobId, Completion command) {
        IngestionPolicy.worker(command.workerId());
        if (command.eventId() == null
                || !command.eventId().matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var j = locked(context, jobId);
        var result = json.object(command.manifestJson());
        var input = json.object(j.inputSnapshotJson);
        for (String key :
                List.of("tenantId", "kbId", "documentId", "versionId", "jobId", "manifestId")) {
            if (!result.path(key).asText().equals(input.path(key).asText())
                    || result.path(key).isMissingNode())
                throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        }
        IngestionEventPayloads.validateCompletion(j, input, result);
        IngestionPolicy.live(
                j, command.attempt(), command.fencingToken(), command.workerId(), clock.instant());
        // H4 is intentionally a real fail-closed mapper UPDATE. No permissive Java bypass.
        if (!jobs.acceptCompletionFence(
                j.tenantId,
                j.id,
                command.attempt(),
                command.fencingToken(),
                command.workerId(),
                clock.instant())) throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        j = IngestionApplicationService.requireJob(jobs.lock(j.tenantId, j.id));
        j.resultSummaryJson = json.write(result.put("eventId", command.eventId()));
        jobs.save(j);
        // Validation is durable. A Java validation worker resumes it independently of the MQ ACK.
    }

    @Transactional
    public int rescue(ExecutionContext context, int limit) {
        if (limit < 1 || limit > 100) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        // The adapter takes the tenant control lock before this bounded SKIP LOCKED scan.
        knowledge.lockTenant(context);
        var rows =
                jobs.recoverable(
                        IngestionApplicationService.tenant(context), clock.instant(), limit);
        for (var j : rows) {
            if ("CANCEL_REQUESTED".equals(j.status)) {
                j.status = "CANCELLED";
                j.finishedAt = clock.instant();
                j.fencingToken++;
                jobs.save(j);
            } else if ("VALIDATING".equals(j.status)) {
                // Keep durable accepted result, renew Java lease; validation resumes through
                // validate().
                j.workerId = null;
                j.leaseExpiresAt = null;
                jobs.save(j);
            } else if ("RETRY_WAIT".equals(j.status)) {
                j.status = "QUEUED";
                j.stage = "QUEUED";
                j.progressPercent = 0;
                j.inputSnapshotJson =
                        knowledge.prepareAttempt(
                                context,
                                new ResourceId(j.id),
                                new ResourceId(j.versionId),
                                j.jobType,
                                j.attempt,
                                j.fencingToken,
                                j.inputSnapshotJson);
                jobs.save(j);
                enqueue(context, j);
            } else {
                j.fencingToken++;
                j.workerId = null;
                j.leaseExpiresAt = null;
                j.errorCode = "LEASE_EXPIRED";
                if (j.attempt >= j.maxAttempts) {
                    j.status = "FAILED";
                    j.finishedAt = clock.instant();
                } else {
                    int delay = j.attempt == 1 ? 30 : 120;
                    j.attempt++;
                    j.status = "RETRY_WAIT";
                    j.nextRetryAt =
                            clock.instant()
                                    .plusSeconds(delay + ThreadLocalRandom.current().nextInt(0, 6));
                    j.resultSummaryJson = null;
                }
                jobs.save(j);
            }
        }
        return rows.size();
    }

    private String assignment(IngestJob j) {
        var input = json.object(j.inputSnapshotJson);
        input.set("indexBuildAllocations", IngestionEventPayloads.workerAllocations(input, json));
        var source = input.path("source");
        var grant =
                storage.signRead(
                        source.path("bucket").asText(),
                        source.path("objectKey").asText(),
                        source.path("versionId").asText(),
                        source.path("sha256").asText(),
                        clock.instant().plusSeconds(60));
        var object =
                json.fresh()
                        .put("url", grant.url())
                        .put("expiresAt", grant.expiresAt().toString())
                        .put("sha256", grant.sha256())
                        .put("mediaType", source.path("mediaType").asText())
                        .put("fileName", source.path("fileName").asText());
        input.set("source", object);
        if (!"INGEST".equals(j.jobType)) {
            var manifest = input.path("existingManifestObject");
            var signed =
                    storage.signRead(
                            source.path("bucket").asText(),
                            manifest.path("objectKey").asText(),
                            manifest.path("versionId").asText(),
                            manifest.path("sha256").asText(),
                            clock.instant().plusSeconds(60));
            input.set(
                    "existingManifestSource",
                    json.fresh()
                            .put("url", signed.url())
                            .put("expiresAt", signed.expiresAt().toString())
                            .put("sha256", signed.sha256()));
        }
        return json.write(input);
    }

    private IngestJob locked(ExecutionContext context, ResourceId id) {
        var j =
                IngestionApplicationService.requireJob(
                        jobs.find(IngestionApplicationService.tenant(context), id.value()));
        knowledge.lockJobResource(context, new ResourceId(j.documentId));
        return IngestionApplicationService.requireJob(jobs.lock(j.tenantId, j.id));
    }

    private void enqueue(ExecutionContext context, IngestJob j) {
        var p = IngestionEventPayloads.command(j, json);
        outbox.append(context, "document.ingest.v1", new ResourceId(j.id), json.write(p));
    }
}
