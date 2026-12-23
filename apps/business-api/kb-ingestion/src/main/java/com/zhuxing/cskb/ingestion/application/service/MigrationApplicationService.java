package com.zhuxing.cskb.ingestion.application.service;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.MigrationCoordinator;
import com.zhuxing.cskb.ingestion.application.gateway.*;
import com.zhuxing.cskb.ingestion.domain.model.*;
import com.zhuxing.cskb.ingestion.domain.repository.*;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionTemplate;

public class MigrationApplicationService implements MigrationCoordinator {
    private final EmbeddingMigrationRepository migrations;
    private final IngestJobRepository jobs;
    private final MigrationKnowledge knowledge;
    private final IngestionKnowledge ingestion;
    private final IngestionIdempotency idempotency;
    private final IngestionOutbox outbox;
    private final IdGenerator ids;
    private final Clock clock;
    private final IngestionJson json;
    private final TransactionTemplate tx;

    public MigrationApplicationService(
            EmbeddingMigrationRepository migrations,
            IngestJobRepository jobs,
            MigrationKnowledge knowledge,
            IngestionKnowledge ingestion,
            IngestionIdempotency idempotency,
            IngestionOutbox outbox,
            IdGenerator ids,
            Clock clock,
            IngestionJson json,
            TransactionTemplate tx) {
        this.migrations = migrations;
        this.jobs = jobs;
        this.knowledge = knowledge;
        this.ingestion = ingestion;
        this.idempotency = idempotency;
        this.outbox = outbox;
        this.ids = ids;
        this.clock = clock;
        this.json = json;
        this.tx = tx;
    }

    public Status plan(ExecutionContext context, String key, Plan command) {
        admin(context);
        com.zhuxing.cskb.ingestion.domain.policy.IngestionPolicy.key(key);
        if (command.targetGeneration() == null
                || !command.targetGeneration().matches("[A-Za-z0-9_-]{1,64}")
                || command.targetProfileId() == null)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var mapping =
                idempotency.execute(
                        context,
                        "ingestion.migration.plan.v1",
                        key,
                        command,
                        () -> {
                            var current = knowledge.lockTenant(context);
                            if (!migrations.open(tenant(context)).isEmpty()
                                    || command.targetGeneration().equals(current.generation()))
                                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                            knowledge.validateTarget(
                                    context, command.targetGeneration(), command.targetProfileId());
                            var m = new EmbeddingMigration();
                            m.id = ids.next().value();
                            m.tenantId = tenant(context);
                            m.createdBy = IngestionApplicationService.member(context);
                            m.updatedBy = m.createdBy;
                            m.sourceGeneration = current.generation();
                            m.targetGeneration = command.targetGeneration();
                            m.sourceProfileId = current.profileId().value();
                            m.targetProfileId = command.targetProfileId().value();
                            m.status = "PLANNED";
                            m.configRevision = current.configRevision();
                            m.rowVersion = 1;
                            migrations.insert(m);
                            return new IngestionIdempotency.Result(
                                    "MIGRATION",
                                    new ResourceId(m.id),
                                    202,
                                    json.write(
                                            json.fresh()
                                                    .put("migrationId", m.id)
                                                    .put("status", m.status)
                                                    .put("resourceType", "MIGRATION")));
                        });
        return status(context, mapping.resourceId());
    }

    public Status startDualWrite(ExecutionContext context, ResourceId id) {
        admin(context);
        return Objects.requireNonNull(
                tx.execute(
                        ignored -> {
                            var current = knowledge.lockTenant(context);
                            var m = locked(context, id);
                            if (!"PLANNED".equals(m.status)
                                    || m.configRevision != current.configRevision()
                                    || !m.sourceGeneration.equals(current.generation()))
                                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                            knowledge.enableDualWrite(context, m.targetGeneration);
                            m.status = "DUAL_WRITE";
                            migrations.save(m);
                            return view(m);
                        }));
    }

    public int buildBatch(ExecutionContext context, ResourceId id, String after, int limit) {
        admin(context);
        if (limit < 1 || limit > 100) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        if (after != null) new ResourceId(after);
        return Objects.requireNonNull(
                tx.execute(
                        ignored -> {
                            knowledge.lockTenant(context);
                            var m = locked(context, id);
                            if (!List.of("DUAL_WRITE", "BUILDING").contains(m.status))
                                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                            var candidates =
                                    knowledge.rebuildCandidates(
                                            context, m.targetGeneration, after, limit);
                            for (var c : candidates) {
                                // The tenant control lock serializes scheduling across generations.
                                // A version has one currentJobId, so never replace an in-flight
                                // rebuild.
                                if (jobs.rebuildPending(
                                        tenant(context), c.manifestId().value(), null)) continue;
                                var j = new IngestJob();
                                j.id = ids.next().value();
                                j.tenantId = tenant(context);
                                j.documentId = c.documentId().value();
                                j.versionId = c.versionId().value();
                                j.manifestId = c.manifestId().value();
                                j.jobType = "REEMBED";
                                j.status = "QUEUED";
                                j.stage = "QUEUED";
                                j.attempt = 1;
                                j.maxAttempts = 3;
                                j.fencingToken = 1;
                                j.rowVersion = 1;
                                j.createdBy =
                                        context.tenant().memberId() == null
                                                ? null
                                                : context.tenant().memberId().value();
                                j.updatedBy = j.createdBy;
                                j.idempotencyKey =
                                        "migration:" + m.id + ":" + c.manifestId().value();
                                j.traceId = context.request().traceId();
                                var snapshot =
                                        json.object(c.assignmentJson())
                                                .put("desiredGeneration", m.targetGeneration)
                                                .put("jobId", j.id)
                                                .put("jobType", "REEMBED");
                                j.inputSnapshotJson = json.write(snapshot);
                                jobs.insert(j);
                                ingestion.setCurrentJob(
                                        context,
                                        c.documentId(),
                                        c.versionId(),
                                        new ResourceId(j.id));
                                j.inputSnapshotJson =
                                        ingestion.prepareAttempt(
                                                context,
                                                new ResourceId(j.id),
                                                c.versionId(),
                                                j.jobType,
                                                1,
                                                1,
                                                j.inputSnapshotJson);
                                jobs.save(j);
                                var payload = IngestionEventPayloads.command(j, json);
                                outbox.append(
                                        context,
                                        "document.ingest.v1",
                                        new ResourceId(j.id),
                                        json.write(payload));
                            }
                            m.status = "BUILDING";
                            migrations.save(m);
                            return candidates.size();
                        }));
    }

    public Status verifyAndActivate(ExecutionContext context, ResourceId id) {
        admin(context);
        var frozen =
                tx.execute(
                        ignored -> {
                            var current = knowledge.lockTenant(context);
                            var m = locked(context, id);
                            if (!List.of("DUAL_WRITE", "BUILDING", "VERIFYING").contains(m.status)
                                    || current.configRevision() != m.configRevision)
                                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                            m.status = "FROZEN";
                            m.coverageWatermark = current.contentEpoch();
                            migrations.save(m);
                            return view(m);
                        });
        Objects.requireNonNull(frozen);
        try {
            var coverage =
                    knowledge.scanCoverageAndEvaluate(
                            context,
                            frozen.targetGeneration(),
                            new ResourceId(
                                    Objects.requireNonNull(
                                                    migrations.find(tenant(context), id.value()))
                                            .targetProfileId));
            return Objects.requireNonNull(
                    tx.execute(
                            ignored -> {
                                var current = knowledge.lockTenant(context);
                                var m = locked(context, id);
                                if (!"FROZEN".equals(m.status)
                                        || expired(m)
                                        || m.coverageWatermark != current.contentEpoch()
                                        || coverage.contentEpoch() != current.contentEpoch()
                                        || coverage.configRevision() != current.configRevision()
                                        || current.configRevision() != m.configRevision
                                        || coverage.ready() != coverage.total()
                                        || !coverage.evaluationPassed()
                                        || coverage.evaluationReportRef() == null)
                                    throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                                knowledge.switchActive(
                                        context,
                                        current,
                                        m.targetGeneration,
                                        new ResourceId(m.targetProfileId),
                                        m.sourceGeneration);
                                m.totalManifests = coverage.total();
                                m.readyManifests = coverage.ready();
                                m.evaluationReportRef = coverage.evaluationReportRef();
                                m.status = "ACTIVE";
                                m.rollbackUntil = clock.instant().plus(Duration.ofDays(7));
                                migrations.save(m);
                                return view(m);
                            }));
        } catch (RuntimeException failure) {
            tx.executeWithoutResult(
                    ignored -> {
                        knowledge.lockTenant(context);
                        var m = locked(context, id);
                        if ("FROZEN".equals(m.status)) {
                            m.status = "FAILED";
                            m.failureCode = "COVERAGE_OR_EVALUATION_FAILED";
                            migrations.save(m);
                            knowledge.disableDualWrite(context);
                        }
                    });
            throw failure;
        }
    }

    public Status rollback(ExecutionContext context, ResourceId id) {
        admin(context);
        var m =
                tx.execute(
                        ignored -> {
                            knowledge.lockTenant(context);
                            var current = locked(context, id);
                            if (!"ACTIVE".equals(current.status)
                                    || current.rollbackUntil == null
                                    || !current.rollbackUntil.isAfter(clock.instant()))
                                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                            current.status = "FROZEN";
                            migrations.save(current);
                            return current;
                        });
        Objects.requireNonNull(m);
        try {
            var coverage =
                    knowledge.scanCoverageAndEvaluate(
                            context, m.sourceGeneration, new ResourceId(m.sourceProfileId));
            return Objects.requireNonNull(
                    tx.execute(
                            ignored -> {
                                var current = knowledge.lockTenant(context);
                                var fresh = locked(context, id);
                                if (!"FROZEN".equals(fresh.status)
                                        || expired(fresh)
                                        || !m.targetGeneration.equals(current.generation())
                                        || coverage.contentEpoch() != current.contentEpoch()
                                        || coverage.configRevision() != current.configRevision()
                                        || coverage.ready() != coverage.total()
                                        || !coverage.evaluationPassed())
                                    throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                                knowledge.switchActive(
                                        context,
                                        current,
                                        m.sourceGeneration,
                                        new ResourceId(m.sourceProfileId),
                                        m.targetGeneration);
                                fresh.status = "ROLLBACK_READY";
                                migrations.save(fresh);
                                return view(fresh);
                            }));
        } catch (RuntimeException failure) {
            tx.executeWithoutResult(
                    ignored -> {
                        knowledge.lockTenant(context);
                        var current = locked(context, id);
                        if ("FROZEN".equals(current.status)) {
                            current.status = "ACTIVE";
                            current.failureCode = "ROLLBACK_COVERAGE_FAILED";
                            migrations.save(current);
                        }
                    });
            throw failure;
        }
    }

    public Status status(ExecutionContext context, ResourceId id) {
        admin(context);
        var m = migrations.find(tenant(context), id.value());
        if (m == null) throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        return view(m);
    }

    public void requirePublicationAllowed(ExecutionContext context) {
        tx.executeWithoutResult(
                ignored -> {
                    knowledge.lockTenant(context);
                    if (migrations.open(tenant(context)).stream()
                            .anyMatch(m -> "FROZEN".equals(m.status)))
                        throw new BusinessException(ErrorCode.MIGRATION_FROZEN);
                });
    }

    public List<String> requiredGenerations(ExecutionContext context) {
        return Objects.requireNonNull(
                tx.execute(
                        ignored -> {
                            var current = knowledge.lockTenant(context);
                            var open = migrations.open(tenant(context));
                            for (var m : open) {
                                if (List.of("DUAL_WRITE", "BUILDING", "VERIFYING", "FROZEN")
                                        .contains(m.status))
                                    return List.of(m.sourceGeneration, m.targetGeneration);
                                if (List.of("ACTIVE", "ROLLBACK_READY").contains(m.status)
                                        && m.rollbackUntil != null
                                        && m.rollbackUntil.isAfter(clock.instant()))
                                    return List.of(m.sourceGeneration, m.targetGeneration);
                            }
                            return List.of(current.generation());
                        }));
    }

    public int releaseExpiredFreeze(ExecutionContext context) {
        // Idle tenants may have no embedding profile. Do not enter knowledge control for them.
        // This read is only a hint: open rows are rechecked under the tenant lock below.
        if (!migrations.hasOpen(tenant(context))) return 0;
        return Objects.requireNonNull(
                tx.execute(
                        ignored -> {
                            var tenantState = knowledge.lockTenant(context);
                            int count = 0;
                            for (var m : migrations.open(tenant(context))) {
                                if ("FROZEN".equals(m.status) && expired(m)) {
                                    m.status =
                                            m.targetGeneration.equals(tenantState.generation())
                                                    ? "ACTIVE"
                                                    : "VERIFYING";
                                    m.failureCode = "FREEZE_TIMEOUT";
                                    migrations.save(m);
                                    count++;
                                } else if (List.of("ACTIVE", "ROLLBACK_READY").contains(m.status)
                                        && m.rollbackUntil != null
                                        && !m.rollbackUntil.isAfter(clock.instant())) {
                                    m.status = "CLOSED";
                                    knowledge.disableDualWrite(context);
                                    migrations.save(m);
                                    count++;
                                }
                            }
                            return count;
                        }));
    }

    private boolean expired(EmbeddingMigration m) {
        return m.updatedAt == null || !m.updatedAt.plusSeconds(120).isAfter(clock.instant());
    }

    private EmbeddingMigration locked(ExecutionContext c, ResourceId id) {
        var m = migrations.lock(tenant(c), id.value());
        if (m == null) throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        return m;
    }

    private static String tenant(ExecutionContext c) {
        return IngestionApplicationService.tenant(c);
    }

    private static void admin(ExecutionContext c) {
        if (!c.tenant().permissions().contains("model:configure"))
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
    }

    private Status view(EmbeddingMigration m) {
        return new Status(
                new ResourceId(m.id),
                m.status,
                m.sourceGeneration,
                m.targetGeneration,
                m.totalManifests,
                m.readyManifests,
                m.rollbackUntil,
                m.failureCode,
                m.rowVersion);
    }
}
