package com.zhuxing.cskb.ingestion.application.service;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.DeletionCoordinator;
import com.zhuxing.cskb.ingestion.application.gateway.*;
import com.zhuxing.cskb.ingestion.domain.model.*;
import com.zhuxing.cskb.ingestion.domain.policy.*;
import com.zhuxing.cskb.ingestion.domain.repository.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionTemplate;

public class DeletionApplicationService implements DeletionCoordinator {
    private final DeletionRequestRepository requests;
    private final DeletionStepRepository steps;
    private final IngestJobRepository jobs;
    private final FileUploadRepository files;
    private final DeletionEffects effects;
    private final IngestionKnowledge knowledge;
    private final IngestionIdempotency idempotency;
    private final IngestionOutbox outbox;
    private final IdGenerator ids;
    private final Clock clock;
    private final IngestionJson json;
    private final TransactionTemplate tx;

    public DeletionApplicationService(
            DeletionRequestRepository requests,
            DeletionStepRepository steps,
            IngestJobRepository jobs,
            FileUploadRepository files,
            DeletionEffects effects,
            IngestionKnowledge knowledge,
            IngestionIdempotency idempotency,
            IngestionOutbox outbox,
            IdGenerator ids,
            Clock clock,
            IngestionJson json,
            TransactionTemplate tx) {
        this.requests = requests;
        this.steps = steps;
        this.jobs = jobs;
        this.files = files;
        this.effects = effects;
        this.knowledge = knowledge;
        this.idempotency = idempotency;
        this.outbox = outbox;
        this.ids = ids;
        this.clock = clock;
        this.json = json;
        this.tx = tx;
    }

    public int runDue(ExecutionContext context, String owner, int limit) {
        if (limit < 1 || limit > 100) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var due =
                tx.execute(
                        ignored -> {
                            knowledge.lockTenant(context);
                            return requests.due(tenant(context), clock.instant(), limit);
                        });
        int completed = 0;
        for (var request : Objects.requireNonNull(due)) {
            try {
                var lease = claim(context, new ResourceId(request.id), owner);
                if (lease != null) {
                    execute(context, lease);
                    completed++;
                }
            } catch (RuntimeException failure) {
                // Conflicting claims and a failed external step do not starve other intents.
            }
        }
        return completed;
    }

    public Status request(ExecutionContext context, String key, Delete command) {
        IngestionPolicy.key(key);
        DeletionPolicy.resource(command.resourceType(), command.reasonCode());
        var result =
                idempotency.execute(
                        context,
                        "ingestion.deletion.request.v1",
                        key,
                        command,
                        () -> {
                            ResourceId requestId = ids.next();
                            var scope =
                                    effects.blockAndSnapshot(
                                            context,
                                            command.resourceType(),
                                            command.resourceId(),
                                            command.expectedRowVersion(),
                                            command.confirmName(),
                                            requestId);
                            var snapshot = json.object(scope.snapshotJson());
                            snapshot.put("resourceType", command.resourceType())
                                    .put("resourceId", command.resourceId().value());
                            var d = new DeletionRequest();
                            d.id = requestId.value();
                            d.tenantId = IngestionApplicationService.tenant(context);
                            d.requestKey = key;
                            d.resourceType = command.resourceType();
                            d.resourceId = command.resourceId().value();
                            d.requestedBy = IngestionApplicationService.member(context);
                            d.createdBy = d.requestedBy;
                            d.updatedBy = d.requestedBy;
                            d.reasonCode = command.reasonCode();
                            d.status = "ACCEPTED";
                            d.rowVersion = 1;
                            d.scopeSnapshotJson = json.write(snapshot);
                            d.deadlineAt = clock.instant().plus(Duration.ofHours(24));
                            d.traceId = context.request().traceId();
                            requests.insert(d);
                            // Same transaction as durable intent and access-blocking, BEFORE any
                            // external ledger call.
                            jobs.cancelDocuments(d.tenantId, scope.documentIds());
                            for (String stage : DeletionPolicy.STAGES) {
                                var s = new DeletionStep();
                                s.id = ids.next().value();
                                s.tenantId = d.tenantId;
                                s.requestId = d.id;
                                s.stepKey = stage;
                                s.targetRef = d.resourceType + ":" + d.resourceId;
                                s.status = stage.equals("BLOCK_ACCESS") ? "SUCCEEDED" : "PENDING";
                                s.rowVersion = 1;
                                s.fencingToken = 1;
                                if (stage.equals("BLOCK_ACCESS")) {
                                    s.completedAt = clock.instant();
                                    s.resultHash = digest(d.scopeSnapshotJson);
                                }
                                steps.insert(s);
                            }
                            // This durable intent is driven by runDue; cleanup is not dispatched to
                            // Worker.
                            return new IngestionIdempotency.Result(
                                    "DELETION",
                                    new ResourceId(d.id),
                                    202,
                                    json.write(
                                            json.fresh()
                                                    .put("deleteRequestId", d.id)
                                                    .put("status", d.status)
                                                    .put("resourceType", "DELETION")));
                        });
        return status(context, result.resourceId());
    }

    public Status status(ExecutionContext context, ResourceId id) {
        return Objects.requireNonNull(
                tx.execute(
                        ignored -> {
                            var d = require(requests.find(tenant(context), id.value()));
                            effects.authorizeStatus(context, d.scopeSnapshotJson);
                            return projection(d, steps.byRequest(d.tenantId, d.id));
                        }));
    }

    public Lease claim(ExecutionContext context, ResourceId id, String owner) {
        IngestionPolicy.worker(owner);
        return tx.execute(
                ignored -> {
                    knowledge.lockTenant(context);
                    var d = require(requests.lock(tenant(context), id.value()));
                    if ("COMPLETED".equals(d.status) || "FAILED_REQUIRES_ACTION".equals(d.status))
                        return null;
                    var all = steps.byRequest(d.tenantId, d.id);
                    for (var s : all) {
                        boolean eligible =
                                "PENDING".equals(s.status)
                                        || ("RETRY_WAIT".equals(s.status)
                                                && !s.nextRetryAt.isAfter(clock.instant()))
                                        || ("RUNNING".equals(s.status)
                                                && !s.leaseExpiresAt.isAfter(clock.instant()));
                        if (!eligible || !DeletionPolicy.ready(s.stepKey, all)) continue;
                        s.fencingToken++;
                        s.attempt++;
                        s.status = "RUNNING";
                        s.leaseOwner = owner;
                        s.leaseExpiresAt = clock.instant().plusSeconds(60);
                        steps.save(s);
                        d.status = "RUNNING";
                        requests.save(d);
                        return new Lease(
                                id,
                                new ResourceId(s.id),
                                s.stepKey,
                                owner,
                                s.fencingToken,
                                s.leaseExpiresAt);
                    }
                    return null;
                });
    }

    public void execute(ExecutionContext context, Lease lease) {
        if (lease == null) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var scope =
                tx.execute(
                        ignored -> {
                            knowledge.lockTenant(context);
                            var d =
                                    require(
                                            requests.lock(
                                                    tenant(context),
                                                    lease.deleteRequestId().value()));
                            live(steps.lock(d.tenantId, lease.stepId().value()), lease);
                            return d.scopeSnapshotJson;
                        });
        DeletionEffects.Receipt receipt = null;
        String resultHash;
        try {
            switch (lease.stage()) {
                case "EXPORT_LEDGER" -> {
                    receipt =
                            effects.exportImmutableLedger(context, lease.deleteRequestId(), scope);
                    if (receipt == null
                            || receipt.ledgerKey() == null
                            || receipt.ledgerKey().isBlank()
                            || receipt.confirmedAt() == null
                            || receipt.highWatermark() < 1)
                        throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
                }
                case "CANCEL_INFLIGHT" -> effects.cancelInflight(context, scope);
                case "SEARCH_ALL_BUILDS" -> effects.sweepSearchAllBuilds(context, scope);
                case "OBJECT_ALL_VERSIONS" -> effects.sweepObjectAllVersions(context, scope);
                case "DB_TEXT_AND_DERIVED" -> effects.maskDatabaseTextAndDerived(context, scope);
                case "VERIFY" -> {
                    var v = effects.finalSweepAndVerify(context, scope);
                    if (v != null && !v.oldWritersExpired()) {
                        deferWriters(context, lease, scope);
                        return;
                    }
                    if (v == null
                            || !v.allOnlineCopiesAbsent()
                            || !v.oldWritersExpired()
                            || v.sha256() == null
                            || !v.sha256().matches("[a-f0-9]{64}"))
                        throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
                    finish(context, lease, v.sha256(), null);
                    return;
                }
                case "COMPLETE" -> {
                    /* MarkDeleted is done below in the final database transaction. */
                }
                default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            }
            resultHash = digest(lease.stage() + ":" + scope);
        } catch (RuntimeException error) {
            tx.executeWithoutResult(
                    ignored -> {
                        knowledge.lockTenant(context);
                        var d =
                                require(
                                        requests.lock(
                                                tenant(context), lease.deleteRequestId().value()));
                        var s = steps.lock(d.tenantId, lease.stepId().value());
                        live(s, lease);
                        s.safeErrorCode = "DEPENDENCY_UNAVAILABLE";
                        s.status = s.attempt >= 3 ? "FAILED" : "RETRY_WAIT";
                        s.nextRetryAt = clock.instant().plusSeconds(s.attempt == 1 ? 30 : 120);
                        s.leaseOwner = null;
                        s.leaseExpiresAt = null;
                        steps.save(s);
                        d.status =
                                "FAILED".equals(s.status) ? "FAILED_REQUIRES_ACTION" : "RETRY_WAIT";
                        requests.save(d);
                    });
            throw error;
        }
        finish(context, lease, resultHash, receipt);
    }

    private void deferWriters(ExecutionContext context, Lease lease, String scope) {
        Instant expires;
        try {
            expires = Instant.parse(json.object(scope).path("writersExpireAt").asText());
        } catch (RuntimeException malformedSnapshot) {
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        }
        Instant due = expires.isAfter(clock.instant()) ? expires : clock.instant().plusSeconds(60);
        tx.executeWithoutResult(
                ignored -> {
                    knowledge.lockTenant(context);
                    var request =
                            require(
                                    requests.lock(
                                            tenant(context), lease.deleteRequestId().value()));
                    var step = steps.lock(request.tenantId, lease.stepId().value());
                    live(step, lease);
                    step.status = "RETRY_WAIT";
                    step.attempt = Math.max(0, step.attempt - 1);
                    step.nextRetryAt = due;
                    step.leaseOwner = null;
                    step.leaseExpiresAt = null;
                    step.safeErrorCode = null;
                    steps.save(step);
                    request.status = "RETRY_WAIT";
                    requests.save(request);
                });
    }

    private void finish(
            ExecutionContext context, Lease lease, String hash, DeletionEffects.Receipt receipt) {
        tx.executeWithoutResult(
                ignored -> {
                    knowledge.lockTenant(context);
                    var d =
                            require(
                                    requests.lock(
                                            tenant(context), lease.deleteRequestId().value()));
                    var all = steps.byRequest(d.tenantId, d.id);
                    var s =
                            all.stream()
                                    .filter(row -> row.id.equals(lease.stepId().value()))
                                    .findFirst()
                                    .orElseThrow(
                                            () ->
                                                    new BusinessException(
                                                            ErrorCode.RESOURCE_UNAVAILABLE));
                    live(s, lease);
                    if (!DeletionPolicy.ready(s.stepKey, all))
                        throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                    if (receipt != null) {
                        d.externalLedgerKey = receipt.ledgerKey();
                        d.externalLedgerConfirmedAt = receipt.confirmedAt();
                    }
                    s.status = "SUCCEEDED";
                    s.resultHash = hash;
                    s.completedAt = clock.instant();
                    s.leaseOwner = null;
                    s.leaseExpiresAt = null;
                    steps.save(s);
                    if ("COMPLETE".equals(s.stepKey)) {
                        if (d.externalLedgerKey == null
                                || d.externalLedgerConfirmedAt == null
                                || !DeletionPolicy.complete(all))
                            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                        effects.markDeleted(context, d.scopeSnapshotJson);
                        d.status = "COMPLETED";
                        d.completedAt = clock.instant();
                    }
                    requests.save(d);
                });
    }

    public void replayAfterRestore(ExecutionContext context, Instant cutoff) {
        if (cutoff == null || cutoff.isAfter(clock.instant()))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        effects.replayLatestLedger(context, cutoff);
    }

    public int expireUnconfirmedUploads(ExecutionContext context, int limit) {
        if (limit < 1 || limit > 100) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var expired =
                tx.execute(
                        ignored -> {
                            knowledge.lockTenant(context);
                            var rows =
                                    files.expired(
                                            tenant(context),
                                            clock.instant().minus(Duration.ofHours(24)),
                                            limit);
                            rows.forEach(
                                    f -> {
                                        f.status = "DELETING";
                                        files.save(f);
                                    });
                            return rows;
                        });
        for (var f : Objects.requireNonNull(expired)) {
            effects.purgeUnconfirmedUpload(context, f.bucket, f.objectKey);
            tx.executeWithoutResult(
                    ignored -> {
                        knowledge.lockTenant(context);
                        var current = files.lock(f.tenantId, f.id);
                        if (current != null && "DELETING".equals(current.status)) {
                            current.status = "DELETED";
                            current.deletedAt = clock.instant();
                            files.save(current);
                        }
                    });
        }
        return expired.size();
    }

    private void live(DeletionStep s, Lease l) {
        if (s == null
                || !"RUNNING".equals(s.status)
                || s.fencingToken != l.fencingToken()
                || !l.owner().equals(s.leaseOwner)
                || !l.stage().equals(s.stepKey)
                || !l.deleteRequestId().value().equals(s.requestId)
                || s.leaseExpiresAt == null
                || !s.leaseExpiresAt.isAfter(clock.instant()))
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
    }

    private static String tenant(ExecutionContext c) {
        return IngestionApplicationService.tenant(c);
    }

    private static DeletionRequest require(DeletionRequest d) {
        if (d == null) throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        return d;
    }

    private Status projection(DeletionRequest d, List<DeletionStep> all) {
        return new Status(
                new ResourceId(d.id),
                d.status,
                d.deadlineAt,
                d.completedAt,
                all.stream().map(s -> new Step(s.stepKey, s.status, s.safeErrorCode)).toList());
    }

    private static String digest(String value) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
