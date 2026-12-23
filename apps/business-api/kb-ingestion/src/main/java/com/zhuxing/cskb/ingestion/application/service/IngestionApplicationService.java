package com.zhuxing.cskb.ingestion.application.service;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.IngestionFacade;
import com.zhuxing.cskb.ingestion.application.gateway.*;
import com.zhuxing.cskb.ingestion.domain.model.FileUpload;
import com.zhuxing.cskb.ingestion.domain.model.IngestJob;
import com.zhuxing.cskb.ingestion.domain.policy.IngestionPolicy;
import com.zhuxing.cskb.ingestion.domain.repository.FileUploadRepository;
import com.zhuxing.cskb.ingestion.domain.repository.IngestJobRepository;
import java.time.Clock;
import org.springframework.transaction.annotation.Transactional;

public class IngestionApplicationService implements IngestionFacade {
    private final FileUploadRepository files;
    private final IngestJobRepository jobs;
    private final IngestionKnowledge knowledge;
    private final IngestionObjectStore storage;
    private final IngestionIdempotency idempotency;
    private final IngestionOutbox outbox;
    private final IdGenerator ids;
    private final Clock clock;
    private final IngestionJson json;
    private final String bucket;

    public IngestionApplicationService(
            FileUploadRepository files,
            IngestJobRepository jobs,
            IngestionKnowledge knowledge,
            IngestionObjectStore storage,
            IngestionIdempotency idempotency,
            IngestionOutbox outbox,
            IdGenerator ids,
            Clock clock,
            IngestionJson json,
            String bucket) {
        this.files = files;
        this.jobs = jobs;
        this.knowledge = knowledge;
        this.storage = storage;
        this.idempotency = idempotency;
        this.outbox = outbox;
        this.ids = ids;
        this.clock = clock;
        this.json = json;
        this.bucket = bucket;
    }

    @Transactional
    public ResourceId requireModelCallOwner(
            com.zhuxing.cskb.common.context.TenantContext context, ResourceId jobId) {
        var j = liveModelCallJob(context, jobId);
        return new ResourceId(j.createdBy);
    }

    @Transactional
    public boolean assignedEmbeddingProfile(
            TenantContext context,
            ResourceId jobId,
            ResourceId profileId,
            int revision,
            String signature) {
        if (context == null
                || jobId == null
                || profileId == null
                || revision < 1
                || signature == null
                || !signature.matches("[a-f0-9]{64}")) return false;
        IngestJob job;
        try {
            job = liveModelCallJob(context, jobId);
        } catch (BusinessException rejected) {
            if (rejected.code() == ErrorCode.RESOURCE_UNAVAILABLE
                    || rejected.code() == ErrorCode.EVIDENCE_INVALID
                    || rejected.code() == ErrorCode.VERSION_CONFLICT) return false;
            throw rejected;
        }
        var snapshot = json.object(job.inputSnapshotJson);
        if (!job.id.equals(snapshot.path("jobId").asText())
                || !job.tenantId.equals(snapshot.path("tenantId").asText())
                || !job.documentId.equals(snapshot.path("documentId").asText())
                || !job.versionId.equals(snapshot.path("versionId").asText())
                || !snapshot.path("attempt").isIntegralNumber()
                || snapshot.path("attempt").asLong() != job.attempt
                || !snapshot.path("fencingToken").isIntegralNumber()
                || snapshot.path("fencingToken").asLong() != job.fencingToken) return false;
        var allocations = snapshot.path("indexBuildAllocations");
        if (!allocations.isArray() || allocations.isEmpty() || allocations.size() > 2) return false;
        for (var allocation : allocations) {
            var allocatedRevision = allocation.path("profileRevision");
            if (allocation.path("modelProfileId").isTextual()
                    && profileId.value().equals(allocation.path("modelProfileId").asText())
                    && allocatedRevision.isIntegralNumber()
                    && allocatedRevision.canConvertToInt()
                    && allocatedRevision.intValue() == revision
                    && allocation.path("embeddingSignature").isTextual()
                    && signature.equals(allocation.path("embeddingSignature").asText()))
                return true;
        }
        return false;
    }

    private IngestJob liveModelCallJob(TenantContext context, ResourceId jobId) {
        if (context == null || jobId == null)
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        String tenant = context.tenantId().value();
        var observed = requireJob(jobs.find(tenant, jobId.value()));
        if (!tenant.equals(observed.tenantId)
                || observed.documentId == null
                || observed.versionId == null)
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        // Acquire knowledge's tenant/KB/member/document/version locks before the job lock.
        knowledge.requireCurrentJob(
                context,
                new ResourceId(observed.documentId),
                new ResourceId(observed.versionId),
                jobId);
        var job = requireJob(jobs.lock(tenant, jobId.value()));
        if (!tenant.equals(job.tenantId)
                || !jobId.value().equals(job.id)
                || !observed.documentId.equals(job.documentId)
                || !observed.versionId.equals(job.versionId)
                || !java.util.List.of("INGEST", "REEMBED", "REINDEX").contains(job.jobType)
                || !"RUNNING".equals(job.status)
                || job.attempt < 1
                || job.fencingToken < 1
                || job.workerId == null
                || job.workerId.isBlank()
                || job.leaseExpiresAt == null
                || !job.leaseExpiresAt.isAfter(clock.instant())
                || job.createdBy == null
                || (context.memberId() != null
                        && !context.memberId().value().equals(job.createdBy)))
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        return job;
    }

    public Upload createUpload(ExecutionContext context, String key, CreateUpload command) {
        IngestionPolicy.key(key);
        IngestionPolicy.upload(command.fileName(), command.size(), command.mime());
        var mapping =
                idempotency.execute(
                        context,
                        "ingestion.upload.create.v1",
                        key,
                        command,
                        () -> {
                            knowledge.lockEditor(context, command.kbId());
                            var f = new FileUpload();
                            f.id = ids.next().value();
                            f.tenantId = tenant(context);
                            f.kbId = command.kbId().value();
                            f.uploadedBy = member(context);
                            f.createdBy = f.uploadedBy;
                            f.updatedBy = f.uploadedBy;
                            f.bucket = bucket;
                            f.objectKey = "quarantine/" + f.tenantId + "/" + f.id + "/original";
                            f.originalName = command.fileName();
                            f.declaredMime = command.mime();
                            f.expectedSize = command.size();
                            f.status = "PENDING_UPLOAD";
                            f.uploadExpiresAt = clock.instant().plusSeconds(300);
                            f.idempotencyKey = key;
                            f.rowVersion = 1;
                            files.insert(f);
                            return summary(
                                    "FILE",
                                    f.id,
                                    201,
                                    json.fresh().put("fileObjectId", f.id).put("status", f.status));
                        });
        var f = requireFile(files.find(tenant(context), mapping.resourceId().value()));
        if (!member(context).equals(f.uploadedBy)
                || !"PENDING_UPLOAD".equals(f.status)
                || !f.uploadExpiresAt.isAfter(clock.instant()))
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        var grant =
                storage.presign(
                        f.bucket, f.objectKey, f.expectedSize, f.declaredMime, f.uploadExpiresAt);
        return new Upload(new ResourceId(f.id), grant.url(), grant.expiresAt(), grant.headers());
    }

    public Accepted completeUpload(
            ExecutionContext context, ResourceId fileId, String key, CompleteUpload command) {
        IngestionPolicy.key(key);
        IngestionPolicy.complete(command.title(), command.documentId() != null);
        var observed = requireFile(files.find(tenant(context), fileId.value()));
        if (!member(context).equals(observed.uploadedBy))
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        // Object verification and immutable copy happen outside the database transaction.
        IngestionObjectStore.VerifiedObject verified = null;
        if ("PENDING_UPLOAD".equals(observed.status)) {
            if (!observed.uploadExpiresAt.isAfter(clock.instant()))
                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
            verified =
                    storage.verifyAndSeal(
                            observed.bucket, observed.objectKey, IngestionPolicy.MAX_BYTES);
            if (!verified.immutable()
                    || verified.size() != observed.expectedSize
                    || !observed.declaredMime.equals(verified.mime())
                    || verified.sha256() == null
                    || !verified.sha256().matches("[a-f0-9]{64}")
                    || verified.version() == null
                    || verified.version().isBlank()
                    || !verified.bucket().equals(observed.bucket))
                throw new BusinessException(ErrorCode.UNSUPPORTED_FILE);
        }
        var sealed = verified;
        var request = new CompleteRequest(fileId.value(), command.title(), command.documentId());
        var result =
                idempotency.execute(
                        context,
                        "ingestion.upload.complete.v1",
                        key,
                        request,
                        () -> {
                            knowledge.lockEditor(context, new ResourceId(observed.kbId));
                            var f = requireFile(files.lock(tenant(context), fileId.value()));
                            if (!f.kbId.equals(observed.kbId)
                                    || !f.uploadedBy.equals(member(context))
                                    || !"PENDING_UPLOAD".equals(f.status)
                                    || f.rowVersion != observed.rowVersion
                                    || !f.uploadExpiresAt.isAfter(clock.instant())
                                    || sealed == null)
                                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                            f.status = "VERIFIED";
                            f.objectKey = sealed.key();
                            f.objectVersion = sealed.version();
                            f.actualSize = sealed.size();
                            f.sha256 = sealed.sha256();
                            f.detectedMime = sealed.mime();
                            files.save(f);
                            ResourceId jobId = ids.next();
                            var version =
                                    knowledge.createVersion(
                                            context,
                                            new ResourceId(f.kbId),
                                            fileId,
                                            command.title(),
                                            command.documentId(),
                                            jobId,
                                            f.sha256);
                            var j = new IngestJob();
                            j.id = jobId.value();
                            j.tenantId = f.tenantId;
                            j.documentId = version.documentId().value();
                            j.versionId = version.versionId().value();
                            j.jobType = "INGEST";
                            j.status = "QUEUED";
                            j.stage = "QUEUED";
                            j.attempt = 1;
                            j.maxAttempts = 3;
                            j.fencingToken = 1;
                            j.rowVersion = 1;
                            j.createdBy = member(context);
                            j.updatedBy = j.createdBy;
                            j.idempotencyKey = key;
                            j.traceId = context.request().traceId();
                            var snapshot = json.object(version.workerSnapshotJson());
                            snapshot.put("jobId", j.id)
                                    .put("jobType", j.jobType)
                                    .put("tenantId", f.tenantId)
                                    .put("kbId", f.kbId)
                                    .put("documentId", j.documentId)
                                    .put("versionId", j.versionId)
                                    .put("sourceSha256", f.sha256);
                            snapshot.set(
                                    "source",
                                    json.fresh()
                                            .put("bucket", f.bucket)
                                            .put("objectKey", f.objectKey)
                                            .put("versionId", f.objectVersion)
                                            .put("sha256", f.sha256)
                                            .put("byteLength", f.actualSize)
                                            .put("mediaType", f.detectedMime)
                                            .put("fileName", f.originalName));
                            j.inputSnapshotJson = json.write(snapshot);
                            jobs.insert(j);
                            knowledge.setCurrentJob(
                                    context, version.documentId(), version.versionId(), jobId);
                            j.inputSnapshotJson =
                                    knowledge.prepareAttempt(
                                            context,
                                            jobId,
                                            version.versionId(),
                                            j.jobType,
                                            j.attempt,
                                            j.fencingToken,
                                            j.inputSnapshotJson);
                            jobs.save(j);
                            enqueue(context, j);
                            return summary(
                                    "JOB",
                                    j.id,
                                    202,
                                    json.fresh()
                                            .put("documentId", j.documentId)
                                            .put("versionId", j.versionId)
                                            .put("jobId", j.id)
                                            .put("status", "QUEUED"));
                        });
        var s = json.object(result.summaryJson());
        return new Accepted(
                new ResourceId(s.path("documentId").asText()),
                new ResourceId(s.path("versionId").asText()),
                new ResourceId(s.path("jobId").asText()));
    }

    private record CompleteRequest(String fileObjectId, String title, ResourceId documentId) {}

    @Transactional
    public Job job(ExecutionContext context, ResourceId jobId) {
        var j = requireJob(jobs.find(tenant(context), jobId.value()));
        knowledge.lockJobResource(context, new ResourceId(j.documentId));
        return new Job(
                jobId,
                new ResourceId(j.documentId),
                publicStatus(j.status),
                j.stage,
                j.progressPercent,
                IngestionPolicy.retryable(j),
                j.errorCode,
                j.rowVersion);
    }

    public JobAccepted retry(
            ExecutionContext context, ResourceId jobId, String key, long expected) {
        IngestionPolicy.key(key);
        var result =
                idempotency.execute(
                        context,
                        "ingestion.job.retry.v1",
                        key,
                        new RetryRequest(jobId.value(), expected),
                        () -> {
                            var observed = requireJob(jobs.find(tenant(context), jobId.value()));
                            knowledge.lockJobResource(context, new ResourceId(observed.documentId));
                            var old = requireJob(jobs.lock(tenant(context), jobId.value()));
                            if (old.rowVersion != expected || !IngestionPolicy.retryable(old))
                                throw new BusinessException(ErrorCode.VERSION_CONFLICT);
                            old.status = "SUPERSEDED";
                            old.fencingToken++;
                            jobs.save(old);
                            var j = new IngestJob();
                            j.id = ids.next().value();
                            j.tenantId = old.tenantId;
                            j.documentId = old.documentId;
                            j.versionId = old.versionId;
                            j.manifestId = old.manifestId;
                            j.jobType = old.jobType;
                            j.status = "QUEUED";
                            j.stage = "QUEUED";
                            j.attempt = old.attempt + 1;
                            j.maxAttempts = old.maxAttempts;
                            j.fencingToken = old.fencingToken + 1;
                            j.rowVersion = 1;
                            j.createdBy = member(context);
                            j.updatedBy = j.createdBy;
                            j.idempotencyKey = key;
                            j.traceId = context.request().traceId();
                            j.inputSnapshotJson = old.inputSnapshotJson;
                            jobs.insert(j);
                            knowledge.setCurrentJob(
                                    context,
                                    new ResourceId(j.documentId),
                                    new ResourceId(j.versionId),
                                    new ResourceId(j.id));
                            j.inputSnapshotJson =
                                    knowledge.prepareAttempt(
                                            context,
                                            new ResourceId(j.id),
                                            new ResourceId(j.versionId),
                                            j.jobType,
                                            j.attempt,
                                            j.fencingToken,
                                            old.inputSnapshotJson);
                            jobs.save(j);
                            enqueue(context, j);
                            return summary(
                                    "JOB",
                                    j.id,
                                    202,
                                    json.fresh().put("jobId", j.id).put("status", "QUEUED"));
                        });
        return new JobAccepted(result.resourceId(), "QUEUED");
    }

    private record RetryRequest(String jobId, long expectedRowVersion) {}

    @Transactional
    public JobAccepted cancel(ExecutionContext context, ResourceId jobId) {
        var observed = requireJob(jobs.find(tenant(context), jobId.value()));
        knowledge.lockJobResource(context, new ResourceId(observed.documentId));
        var j = requireJob(jobs.lock(tenant(context), jobId.value()));
        if (!IngestionPolicy.terminal(j)) {
            j.fencingToken++;
            j.status = "CANCELLED";
            j.stage = "COMPLETE";
            j.finishedAt = clock.instant();
            jobs.save(j);
        }
        return new JobAccepted(jobId, publicStatus(j.status));
    }

    void enqueue(ExecutionContext context, IngestJob j) {
        var p = IngestionEventPayloads.command(j, json);
        outbox.append(context, "document.ingest.v1", new ResourceId(j.id), json.write(p));
    }

    private IngestionIdempotency.Result summary(
            String type, String id, int status, com.fasterxml.jackson.databind.node.ObjectNode s) {
        return new IngestionIdempotency.Result(
                type, new ResourceId(id), status, json.write(s.put("resourceType", type)));
    }

    static String tenant(ExecutionContext c) {
        return c.tenant().tenantId().value();
    }

    static String member(ExecutionContext c) {
        if (c.tenant() == null || c.tenant().memberId() == null)
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        return c.tenant().memberId().value();
    }

    static FileUpload requireFile(FileUpload f) {
        if (f == null) throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        return f;
    }

    static IngestJob requireJob(IngestJob j) {
        if (j == null) throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        return j;
    }

    private static String publicStatus(String status) {
        return switch (status) {
            case "CANCEL_REQUESTED", "SUPERSEDED" -> "CANCELLED";
            default -> status;
        };
    }
}
