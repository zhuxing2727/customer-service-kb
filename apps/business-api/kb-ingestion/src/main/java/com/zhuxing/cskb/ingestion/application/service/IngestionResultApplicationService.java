package com.zhuxing.cskb.ingestion.application.service;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.IngestionArtifacts;
import com.zhuxing.cskb.ingestion.api.IngestionResultHandler;
import com.zhuxing.cskb.ingestion.api.IngestionWorkerControl;
import com.zhuxing.cskb.ingestion.application.gateway.*;
import com.zhuxing.cskb.ingestion.domain.policy.IngestionPolicy;
import com.zhuxing.cskb.ingestion.domain.repository.IngestJobRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

public class IngestionResultApplicationService implements IngestionResultHandler {
    private final IngestJobRepository jobs;
    private final IngestionKnowledge knowledge;
    private final IngestionWorkerControl workers;
    private final IngestionOutbox outbox;
    private final IngestionJson json;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final IngestionArtifacts artifacts;

    public IngestionResultApplicationService(
            IngestJobRepository jobs,
            IngestionKnowledge knowledge,
            IngestionWorkerControl workers,
            IngestionOutbox outbox,
            IngestionJson json,
            Clock clock,
            TransactionTemplate tx,
            IngestionArtifacts artifacts) {
        this.jobs = jobs;
        this.knowledge = knowledge;
        this.workers = workers;
        this.outbox = outbox;
        this.json = json;
        this.clock = clock;
        this.tx = tx;
        this.artifacts = artifacts;
    }

    @Transactional
    public void acceptResult(ExecutionContext context, String envelopeJson) {
        var envelope = json.object(envelopeJson);
        String tenant = IngestionApplicationService.tenant(context);
        if (!tenant.equals(envelope.path("tenantId").asText())
                || !envelope.path("eventId")
                        .asText()
                        .matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"))
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        var payload = envelope.path("payload");
        if (!payload.isObject()) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var p = ((ObjectNode) payload).deepCopy().put("schemaVersion", 1).put("tenantId", tenant);
        var id = new ResourceId(p.path("jobId").asText());
        if (!id.value().equals(envelope.path("aggregateId").asText()))
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        var observed = IngestionApplicationService.requireJob(jobs.find(tenant, id.value()));
        knowledge.lockJobResource(context, new ResourceId(observed.documentId));
        var j = IngestionApplicationService.requireJob(jobs.lock(tenant, id.value()));
        var input = json.object(j.inputSnapshotJson);
        if (!p.path("jobType").asText().equals(j.jobType))
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        for (String field : List.of("documentId"))
            if (p.hasNonNull(field) && !p.path(field).asText().equals(j.documentId))
                throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        for (String field : List.of("kbId", "versionId"))
            if (p.has(field) && !p.path(field).asText().equals(input.path(field).asText()))
                throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        int attempt = p.path("attempt").asInt();
        long fence = p.path("fencingToken").asLong();
        // Replays from old fenced attempts are recorded by Inbox, then acknowledged without
        // activation.
        if (j.attempt != attempt
                || j.fencingToken != fence
                || IngestionPolicy.terminal(j)
                || "CANCEL_REQUESTED".equals(j.status)) return;
        String type = envelope.path("eventType").asText();
        if ("document.ingest.completed.v1".equals(type)) {
            workers.complete(
                    context,
                    id,
                    new IngestionWorkerControl.Completion(
                            attempt,
                            fence,
                            j.workerId,
                            envelope.path("eventId").asText(),
                            json.write(p)));
        } else if ("document.ingest.failed.v1".equals(type)) {
            IngestionPolicy.live(j, attempt, fence, j.workerId, clock.instant());
            String code = p.path("errorCode").asText();
            Set<String> retryable =
                    Set.of("DEPENDENCY_UNAVAILABLE", "MODEL_TIMEOUT", "SEARCH_UPSTREAM_ERROR");
            Set<String> finalCodes =
                    Set.of(
                            "DOCUMENT_UNPARSABLE",
                            "UNSUPPORTED_FILE",
                            "FILE_TOO_LARGE",
                            "EVIDENCE_INVALID",
                            "VALIDATION_ERROR");
            if (!retryable.contains(code) && !finalCodes.contains(code))
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            j.errorCode = code;
            j.fencingToken++;
            j.workerId = null;
            j.leaseExpiresAt = null;
            if (retryable.contains(code)
                    && p.path("retryable").asBoolean()
                    && j.attempt < j.maxAttempts) {
                int delay = j.attempt == 1 ? 30 : 120;
                j.attempt++;
                j.status = "RETRY_WAIT";
                j.nextRetryAt =
                        clock.instant()
                                .plusSeconds(
                                        delay
                                                + java.util.concurrent.ThreadLocalRandom.current()
                                                        .nextInt(6));
            } else {
                j.status = "FAILED";
                j.finishedAt = clock.instant();
            }
            jobs.save(j);
        } else throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }

    public int validateDue(ExecutionContext context, int limit) {
        if (limit < 1 || limit > 100) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var due =
                tx.execute(
                        ignored ->
                                jobs.validationDue(
                                        IngestionApplicationService.tenant(context),
                                        clock.instant(),
                                        limit));
        int completed = 0;
        for (var candidate : Objects.requireNonNull(due)) {
            try {
                validate(context, new ResourceId(candidate.id));
                completed++;
            } catch (RuntimeException failure) {
                // Another validator/cancellation may have won; skip this row and continue the
                // batch.
            }
        }
        return completed;
    }

    public void validate(ExecutionContext context, ResourceId id) {
        String owner = "java-validator:" + UUID.randomUUID();
        var j =
                tx.execute(
                        ignored -> {
                            var observed =
                                    IngestionApplicationService.requireJob(
                                            jobs.find(
                                                    IngestionApplicationService.tenant(context),
                                                    id.value()));
                            knowledge.lockJobResource(context, new ResourceId(observed.documentId));
                            var current =
                                    IngestionApplicationService.requireJob(
                                            jobs.lock(observed.tenantId, observed.id));
                            if (!"VALIDATING".equals(current.status)
                                    || current.resultSummaryJson == null)
                                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                            if (current.leaseExpiresAt != null
                                    && current.leaseExpiresAt.isAfter(clock.instant()))
                                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                            current.workerId = owner;
                            current.leaseExpiresAt = clock.instant().plusSeconds(60);
                            jobs.save(current);
                            return current;
                        });
        Objects.requireNonNull(j);
        knowledge.validateCompletion(context, id, j.attempt, j.fencingToken, j.resultSummaryJson);
        artifacts.materializeRebuildArtifacts(context, id);
        tx.executeWithoutResult(
                ignored -> {
                    knowledge.lockJobResource(context, new ResourceId(j.documentId));
                    var current =
                            IngestionApplicationService.requireJob(jobs.lock(j.tenantId, j.id));
                    if (!"VALIDATING".equals(current.status)
                            || !owner.equals(current.workerId)
                            || current.attempt != j.attempt
                            || current.fencingToken != j.fencingToken
                            || !current.leaseExpiresAt.isAfter(clock.instant()))
                        throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                    knowledge.acceptCompletion(
                            context,
                            id,
                            current.attempt,
                            current.fencingToken,
                            current.resultSummaryJson);
                    current.status = "SUCCEEDED";
                    current.stage = "COMPLETE";
                    current.progressPercent = 100;
                    current.finishedAt = clock.instant();
                    current.workerId = null;
                    current.leaseExpiresAt = null;
                    jobs.save(current);
                });
    }
}
