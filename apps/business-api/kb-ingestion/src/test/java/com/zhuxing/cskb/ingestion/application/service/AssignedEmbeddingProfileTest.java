package com.zhuxing.cskb.ingestion.application.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.application.gateway.*;
import com.zhuxing.cskb.ingestion.domain.model.IngestJob;
import com.zhuxing.cskb.ingestion.domain.repository.*;
import java.time.*;
import org.junit.jupiter.api.Test;

class AssignedEmbeddingProfileTest {
    private final Instant now = Instant.parse("2026-12-07T00:00:00Z");
    private final IngestJobRepository jobs = mock(IngestJobRepository.class);
    private final IngestionKnowledge knowledge = mock(IngestionKnowledge.class);
    private final IngestionJson json = new IngestionJson(new ObjectMapper());
    private final TenantContext service = new TenantContext(id("1000"), null);
    private final IngestJob job = new IngestJob();
    private final IngestionApplicationService application;

    AssignedEmbeddingProfileTest() {
        job.id = "2000";
        job.tenantId = "1000";
        job.documentId = "3000";
        job.versionId = "4000";
        job.jobType = "REEMBED";
        job.status = "RUNNING";
        job.attempt = 2;
        job.fencingToken = 9;
        job.workerId = "worker-test";
        job.leaseExpiresAt = now.plusSeconds(60);
        job.createdBy = "1301";
        var snapshot =
                json.fresh()
                        .put("tenantId", "1000")
                        .put("jobId", "2000")
                        .put("documentId", "3000")
                        .put("versionId", "4000")
                        .put("attempt", 2)
                        .put("fencingToken", 9);
        snapshot.putArray("indexBuildAllocations")
                .addObject()
                .put("modelProfileId", "5000")
                .put("profileRevision", 3)
                .put("embeddingSignature", "a".repeat(64))
                .put("generation", "g2")
                .put("indexBuildId", "6000")
                .put("dimension", 32)
                .put("physicalIndexRef", "kb_chunks_g2")
                .put("physicalIndex", "kb_chunks_g2");
        job.inputSnapshotJson = json.write(snapshot);
        when(jobs.find("1000", "2000")).thenReturn(job);
        when(jobs.lock("1000", "2000")).thenReturn(job);
        application =
                new IngestionApplicationService(
                        mock(FileUploadRepository.class),
                        jobs,
                        knowledge,
                        mock(IngestionObjectStore.class),
                        mock(IngestionIdempotency.class),
                        mock(IngestionOutbox.class),
                        () -> id("9000"),
                        Clock.fixed(now, ZoneOffset.UTC),
                        json,
                        "fixture");
    }

    @Test
    void exactAssignmentPermitsServiceAndOwningMemberAndLocksKnowledgeBeforeJob() {
        assertTrue(assigned(service));
        var order = inOrder(jobs, knowledge);
        order.verify(jobs).find("1000", "2000");
        order.verify(knowledge).requireCurrentJob(service, id("3000"), id("4000"), id("2000"));
        order.verify(jobs).lock("1000", "2000");
        assertTrue(assigned(new TenantContext(id("1000"), id("1301"))));
        assertFalse(assigned(new TenantContext(id("1000"), id("1302"))));
        assertFalse(assigned(new TenantContext(id("1001"), null)));
    }

    @Test
    void profileRevisionAndSignatureMustMatchOneAllocationAndFieldsCannotBeInferred() {
        assertFalse(
                application.assignedEmbeddingProfile(
                        service, id("2000"), id("5001"), 3, "a".repeat(64)));
        assertFalse(
                application.assignedEmbeddingProfile(
                        service, id("2000"), id("5000"), 4, "a".repeat(64)));
        assertFalse(
                application.assignedEmbeddingProfile(
                        service, id("2000"), id("5000"), 3, "b".repeat(64)));
        var snapshot = json.object(job.inputSnapshotJson);
        var first =
                (com.fasterxml.jackson.databind.node.ObjectNode)
                        snapshot.path("indexBuildAllocations").get(0);
        first.remove("modelProfileId");
        job.inputSnapshotJson = json.write(snapshot);
        assertFalse(assigned(service));
        first.put("modelProfileId", "5000").put("profileRevision", "3");
        job.inputSnapshotJson = json.write(snapshot);
        assertFalse(assigned(service));
    }

    @Test
    void cancelledValidatingExpiredAndStaleSnapshotCannotAuthorize() {
        for (String status :
                java.util.List.of(
                        "QUEUED",
                        "VALIDATING",
                        "SUCCEEDED",
                        "CANCEL_REQUESTED",
                        "CANCELLED",
                        "SUPERSEDED")) {
            job.status = status;
            assertFalse(assigned(service), status);
        }
        job.status = "RUNNING";
        job.leaseExpiresAt = now;
        assertFalse(assigned(service));
        job.leaseExpiresAt = now.plusSeconds(60);
        job.fencingToken++;
        assertFalse(assigned(service));
        job.fencingToken--;
        job.attempt++;
        assertFalse(assigned(service));
    }

    @Test
    void deletedOrReplacedCurrentVersionIsRejectedBeforeJobLock() {
        doThrow(new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE))
                .when(knowledge)
                .requireCurrentJob(service, id("3000"), id("4000"), id("2000"));
        assertFalse(assigned(service));
        verify(jobs, never()).lock(anyString(), anyString());
    }

    @Test
    void publicCommandAndAssignmentProjectionContainOnlyTheSixWorkerFields() {
        var snapshot = json.object(job.inputSnapshotJson);
        var projected = IngestionEventPayloads.workerAllocations(snapshot, json);
        var workerBuild = projected.get(0);
        assertEquals(6, workerBuild.size());
        assertFalse(workerBuild.has("modelProfileId"));
        assertFalse(workerBuild.has("profileRevision"));
        assertTrue(snapshot.path("indexBuildAllocations").get(0).has("modelProfileId"));
        snapshot.put("parserSignature", "parser-v1")
                .put("chunkSignature", "chunk-v1")
                .put("manifestId", "7000");
        snapshot.set("chunkArtifact", json.fresh());
        job.inputSnapshotJson = json.write(snapshot);
        assertEquals(
                projected, IngestionEventPayloads.command(job, json).path("indexBuildAllocations"));
    }

    private boolean assigned(TenantContext context) {
        return application.assignedEmbeddingProfile(
                context, id("2000"), id("5000"), 3, "a".repeat(64));
    }

    private static ResourceId id(String value) {
        return new ResourceId(value);
    }
}
