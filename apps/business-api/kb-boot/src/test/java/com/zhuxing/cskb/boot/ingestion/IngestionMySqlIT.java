package com.zhuxing.cskb.boot.ingestion;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionIdempotency;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionKnowledge;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionObjectStore;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionOutbox;
import com.zhuxing.cskb.ingestion.application.gateway.IngestionRebuildStore;
import com.zhuxing.cskb.ingestion.application.gateway.MigrationKnowledge;
import com.zhuxing.cskb.ingestion.application.service.IngestionApplicationService;
import com.zhuxing.cskb.ingestion.application.service.IngestionArtifactsApplicationService;
import com.zhuxing.cskb.ingestion.application.service.IngestionJson;
import com.zhuxing.cskb.ingestion.application.service.MigrationApplicationService;
import com.zhuxing.cskb.ingestion.domain.repository.FileUploadRepository;
import com.zhuxing.cskb.ingestion.infrastructure.integration.KnowledgeIngestionAdapter;
import com.zhuxing.cskb.ingestion.infrastructure.integration.KnowledgeMigrationAdapter;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper.EmbeddingMigrationMapper;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper.FileUploadMapper;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.repository.MybatisEmbeddingMigrationRepository;
import com.zhuxing.cskb.ingestion.infrastructure.persistence.repository.MybatisFileUploadRepository;
import com.zhuxing.cskb.ingestion.infrastructure.storage.VerifiedRebuildArtifactStore;
import com.zhuxing.cskb.knowledge.api.BuildActivation;
import com.zhuxing.cskb.knowledge.api.DocumentOperations;
import com.zhuxing.cskb.knowledge.api.ManifestImport;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeAssignmentGateway;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeMigrationEvaluation;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestJobGateway;
import com.zhuxing.cskb.knowledge.application.service.IngestionResourcesApplicationService;
import com.zhuxing.cskb.knowledge.application.service.MigrationResourcesApplicationService;
import com.zhuxing.cskb.knowledge.domain.repository.KbMembershipRepository;
import com.zhuxing.cskb.knowledge.domain.repository.KnowledgeControlRepository;
import com.zhuxing.cskb.knowledge.domain.repository.ManifestRepository;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.DocumentChunkMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.DocumentMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.DocumentVersionMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.KnowledgeControlMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.repository.MybatisDocumentRepository;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.repository.MybatisKnowledgeControlRepository;
import com.zhuxing.cskb.platform.api.ObjectStorage;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.storage.S3ObjectStorage;
import com.zhuxing.cskb.platform.infrastructure.storage.S3Signer;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Regular harness suite, real MySQL mapper SQL; deliberately independent of the H4 positive CAS.
 */
class IngestionMySqlIT extends IngestionMySqlFixture {
    @Test
    void idleUnconfiguredTenantSkipsKnowledgeControlAndMigrationLocksInRealSql() throws Exception {
        var migrations = spy(realMigrations());
        var knowledge = spy(realMigrationKnowledge());
        var application = migrationApplication(migrations, knowledge);
        tx.executeWithoutResult(
                transaction -> {
                    transaction.setRollbackOnly();
                    String tenant = seedMigrationTenant(false);
                    try (var scope = context(tenant)) {
                        assertNull(
                                jdbc.queryForObject(
                                        "SELECT active_embedding_profile_id FROM tenants WHERE"
                                                + " id=?",
                                        String.class,
                                        tenant));
                        assertFalse(migrations.hasOpen(tenant));
                        assertEquals(
                                0, application.releaseExpiredFreeze(ExecutionContexts.current()));
                        verifyNoInteractions(knowledge);
                        org.mockito.Mockito.verify(migrations, org.mockito.Mockito.never())
                                .open(org.mockito.ArgumentMatchers.anyString());
                        assertEquals(
                                0L,
                                jdbc.queryForObject(
                                        "SELECT row_version FROM tenants WHERE id=?",
                                        Long.class,
                                        tenant));
                    }
                });
    }

    @Test
    void migrationPresenceMatchesAllOpenStatesAndExcludesOtherTenantsInRealSql() {
        var migrations = realMigrations();
        tx.executeWithoutResult(
                transaction -> {
                    transaction.setRollbackOnly();
                    String tenant = seedMigrationTenant(true);
                    String migration = next();
                    try (var scope = context(tenant)) {
                        assertFalse(migrations.hasOpen(tenant));
                        seedMigration(tenant, migration);
                        for (String status :
                                List.of(
                                        "PLANNED",
                                        "DUAL_WRITE",
                                        "BUILDING",
                                        "VERIFYING",
                                        "FROZEN",
                                        "ACTIVE",
                                        "ROLLBACK_READY",
                                        "FAILED",
                                        "CLOSED")) {
                            jdbc.update(
                                    "UPDATE embedding_migrations SET status=? WHERE tenant_id=? AND"
                                            + " id=?",
                                    status,
                                    tenant,
                                    migration);
                            assertEquals(
                                    !List.of("FAILED", "CLOSED").contains(status),
                                    migrations.hasOpen(tenant),
                                    status);
                        }
                        jdbc.update(
                                "UPDATE embedding_migrations SET status='ACTIVE' WHERE tenant_id=?"
                                        + " AND id=?",
                                tenant,
                                migration);
                        assertTrue(migrations.hasOpen(tenant));
                    }
                    String foreign = seedMigrationTenant(false);
                    try (var scope = context(foreign)) {
                        assertFalse(migrations.hasOpen(foreign));
                    }
                });
    }

    @Test
    void expiredMigrationFreezeRecoversDurablyWithTenantLockBeforeOpenRowLocks() throws Exception {
        var migrations = spy(realMigrations());
        var knowledge = spy(realMigrationKnowledge());
        var application = migrationApplication(migrations, knowledge);
        tx.executeWithoutResult(
                transaction -> {
                    transaction.setRollbackOnly();
                    String tenant = seedMigrationTenant(true);
                    String migration = next();
                    try (var scope = context(tenant)) {
                        seedMigration(tenant, migration);
                        var execution = ExecutionContexts.current();
                        assertEquals(1, application.releaseExpiredFreeze(execution));
                        var order = inOrder(migrations, knowledge);
                        order.verify(migrations).hasOpen(tenant);
                        order.verify(knowledge).lockTenant(execution);
                        order.verify(migrations).open(tenant);
                        var recovered = migrations.find(tenant, migration);
                        assertEquals("VERIFYING", recovered.status);
                        assertEquals("FREEZE_TIMEOUT", recovered.failureCode);
                        assertEquals(2, recovered.rowVersion);
                        assertEquals(0, application.releaseExpiredFreeze(execution));
                        jdbc.update(
                                "UPDATE tenants SET retrieval_generation='migration-target' WHERE"
                                        + " id=?",
                                tenant);
                        jdbc.update(
                                "UPDATE embedding_migrations SET status='FROZEN',updated_at=? WHERE"
                                        + " tenant_id=? AND id=?",
                                Timestamp.from(now.minusSeconds(121)),
                                tenant,
                                migration);
                        assertEquals(1, application.releaseExpiredFreeze(execution));
                        assertEquals("ACTIVE", migrations.find(tenant, migration).status);
                        jdbc.update(
                                "UPDATE embedding_migrations SET status='FROZEN',updated_at=? WHERE"
                                        + " tenant_id=? AND id=?",
                                Timestamp.from(now),
                                tenant,
                                migration);
                        assertEquals(0, application.releaseExpiredFreeze(execution));
                        assertEquals("FROZEN", migrations.find(tenant, migration).status);
                        jdbc.update(
                                "UPDATE tenants SET target_generation='migration-source' WHERE"
                                        + " id=?",
                                tenant);
                        jdbc.update(
                                "UPDATE embedding_migrations SET status='ACTIVE',rollback_until=?"
                                        + " WHERE tenant_id=? AND id=?",
                                Timestamp.from(now.minusSeconds(1)),
                                tenant,
                                migration);
                        assertEquals(1, application.releaseExpiredFreeze(execution));
                        assertEquals("CLOSED", migrations.find(tenant, migration).status);
                        assertNull(
                                jdbc.queryForObject(
                                        "SELECT target_generation FROM tenants WHERE id=?",
                                        String.class,
                                        tenant));
                        assertFalse(migrations.hasOpen(tenant));
                        assertEquals(0, application.releaseExpiredFreeze(execution));
                    }
                });
    }

    private String seedMigrationTenant(boolean configured) {
        String tenant = next();
        jdbc.update(
                "INSERT INTO"
                    + " tenants(id,code,name,status,timezone,retrieval_generation,retention_policy_json)"
                    + " VALUES (?,?,'migration"
                    + " IT','ACTIVE','UTC','migration-source',JSON_OBJECT('schemaVersion',1))",
                tenant,
                "migration-it-" + tenant);
        if (configured) {
            String profile = next();
            jdbc.update(
                    "INSERT INTO"
                        + " model_profiles(id,tenant_id,name,model_type,provider_code,model_name,endpoint_ref,secret_ref,embedding_dimension,max_input_tokens,parameters_json,data_policy_label,status,profile_revision,config_signature)"
                        + " VALUES (?,?,'migration"
                        + " IT','EMBEDDING','fixture','fixture','fixture','fixture',32,1024,JSON_OBJECT('schemaVersion',1),'INTERNAL','ACTIVE',1,?)",
                    profile,
                    tenant,
                    "c".repeat(64));
            jdbc.update(
                    "UPDATE tenants SET active_embedding_profile_id=? WHERE id=?", profile, tenant);
        }
        return tenant;
    }

    private void seedMigration(String tenant, String migration) {
        String profile =
                jdbc.queryForObject(
                        "SELECT active_embedding_profile_id FROM tenants WHERE id=?",
                        String.class,
                        tenant);
        jdbc.update(
                "INSERT INTO"
                    + " embedding_migrations(id,tenant_id,source_generation,target_generation,source_profile_id,target_profile_id,status,config_revision,row_version,updated_at)"
                    + " VALUES (?,?,'migration-source','migration-target',?,?,'FROZEN',1,1,?)",
                migration,
                tenant,
                profile,
                profile,
                Timestamp.from(now.minusSeconds(121)));
    }

    private MybatisEmbeddingMigrationRepository realMigrations() {
        return new MybatisEmbeddingMigrationRepository(
                sql.getMapper(EmbeddingMigrationMapper.class));
    }

    private KnowledgeMigrationAdapter realMigrationKnowledge() throws Exception {
        var repository =
                new MybatisKnowledgeControlRepository(
                        realKnowledgeSession().getMapper(KnowledgeControlMapper.class));
        return new KnowledgeMigrationAdapter(
                new MigrationResourcesApplicationService(
                        repository,
                        mock(KnowledgeAssignmentGateway.class),
                        mock(KnowledgeMigrationEvaluation.class),
                        durableJson));
    }

    private MigrationApplicationService migrationApplication(
            MybatisEmbeddingMigrationRepository migrations, MigrationKnowledge knowledge) {
        return new MigrationApplicationService(
                migrations,
                jobs,
                knowledge,
                mock(IngestionKnowledge.class),
                mock(IngestionIdempotency.class),
                mock(IngestionOutbox.class),
                () -> id(next()),
                Clock.fixed(now, ZoneOffset.UTC),
                json(),
                tx);
    }

    @Test
    void optimisticWriteAndTransactionRollbackPreserveCommittedSnapshot() {
        try (var scope = context("1000")) {
            var first = jobs.find("1000", jobId);
            var stale = jobs.find("1000", jobId);
            tx.executeWithoutResult(
                    ignored -> {
                        first.progressPercent = 81;
                        jobs.save(first);
                    });
            assertEquals(2, first.rowVersion);
            var conflict =
                    assertThrows(
                            BusinessException.class,
                            () -> tx.executeWithoutResult(ignored -> jobs.save(stale)));
            assertEquals(ErrorCode.VERSION_CONFLICT, conflict.code());
            assertThrows(
                    IllegalStateException.class,
                    () ->
                            tx.executeWithoutResult(
                                    ignored -> {
                                        var locked = jobs.lock("1000", jobId);
                                        locked.progressPercent = 95;
                                        jobs.save(locked);
                                        throw new IllegalStateException("ROLLBACK_FIXTURE");
                                    }));
            assertEquals(81, jobs.find("1000", jobId).progressPercent);
            assertEquals(2, jobs.find("1000", jobId).rowVersion);
        }
    }

    @Test
    void tenantScopeAndDeletionCancelFenceArePersisted() {
        try (var scope = context("1001")) {
            assertNull(jobs.find("1001", jobId));
        }
        try (var scope = context("1000")) {
            tx.executeWithoutResult(ignored -> jobs.cancelDocuments("1000", List.of(documentId)));
            var cancelled = jobs.find("1000", jobId);
            assertEquals("CANCEL_REQUESTED", cancelled.status);
            assertEquals(8, cancelled.fencingToken);
            assertEquals(2, cancelled.rowVersion);
        }
    }

    @Test
    void validationScanRequiresDueRetryAndEmptyOrExpiredLeaseAndHonorsLimit() {
        jdbc.update(
                "UPDATE ingest_jobs SET"
                        + " status='VALIDATING',worker_id='java-validator',lease_expires_at=? WHERE"
                        + " tenant_id=1000 AND id=?",
                Timestamp.from(now.plusSeconds(20)),
                jobId);
        try (var scope = context("1000")) {
            assertTrue(
                    jobs.validationDue("1000", now, 1).stream().noneMatch(j -> jobId.equals(j.id)));
            jdbc.update(
                    "UPDATE ingest_jobs SET lease_expires_at=NULL,next_retry_at=? WHERE"
                            + " tenant_id=1000 AND id=?",
                    Timestamp.from(now.plusSeconds(30)),
                    jobId);
            assertTrue(
                    jobs.validationDue("1000", now, 100).stream()
                            .noneMatch(j -> jobId.equals(j.id)));
            jdbc.update(
                    "UPDATE ingest_jobs SET next_retry_at=NULL,updated_at='2000-01-01' WHERE"
                            + " tenant_id=1000 AND id=?",
                    jobId);
            var due = jobs.validationDue("1000", now, 1);
            assertEquals(1, due.size());
            assertEquals(jobId, due.get(0).id);
            jdbc.update(
                    "UPDATE ingest_jobs SET lease_expires_at=? WHERE tenant_id=1000 AND id=?",
                    Timestamp.from(now.minusMillis(1)),
                    jobId);
            assertEquals(jobId, jobs.validationDue("1000", now, 1).get(0).id);
        }
    }

    private final ObjectMapper durableJson = new ObjectMapper();
    private final byte[] originalBytes = "durable upload source".getBytes(StandardCharsets.UTF_8);
    private final java.util.List<String> objectKeys = new java.util.ArrayList<>();
    private final java.util.List<String> additionalJobs = new java.util.ArrayList<>();
    private String fileId;
    private String versionId;
    private String manifestId;
    private String buildId;
    private String chunkId;
    private ObjectNode input;
    private ObjectNode completion;
    private S3ObjectStorage objectReader;
    private S3ObjectStorage objectWriter;

    @Test
    void succeededIngestRequiresTenantVersionManifestStateAndJobTypeInRealSql() {
        seedDurableVersion();
        try (var scope = context("1000")) {
            assertNull(jobs.succeededIngest("1000", versionId, manifestId));
            persistSnapshots("SUCCEEDED");
            assertEquals(jobId, jobs.succeededIngest("1000", versionId, manifestId).id);
            assertNull(jobs.succeededIngest("1000", next(), manifestId));
            assertNull(jobs.succeededIngest("1000", versionId, next()));
            completion.put("manifestId", next());
            persistSnapshots("SUCCEEDED");
            assertNull(jobs.succeededIngest("1000", versionId, manifestId));
            completion.put("manifestId", manifestId);
            input.put("manifestId", next());
            persistSnapshots("SUCCEEDED");
            assertNull(jobs.succeededIngest("1000", versionId, manifestId));
            input.put("manifestId", manifestId);
            for (String status : List.of("VALIDATING", "FAILED", "CANCELLED", "SUPERSEDED")) {
                persistSnapshots(status);
                assertNull(jobs.succeededIngest("1000", versionId, manifestId), status);
            }
            persistSnapshots("SUCCEEDED");
            jdbc.update(
                    "UPDATE ingest_jobs SET job_type='REEMBED' WHERE tenant_id=1000 AND id=?",
                    jobId);
            assertNull(jobs.succeededIngest("1000", versionId, manifestId));
        }
        try (var scope = context("1001")) {
            assertNull(jobs.succeededIngest("1001", versionId, manifestId));
        }
    }

    @Test
    void pendingRebuildUsesDesiredOrAllocatedGenerationAndAnyGenerationBlocksDuplicateScheduling() {
        seedDurableVersion();
        jdbc.update(
                "UPDATE ingest_jobs SET job_type='REEMBED',manifest_id=? WHERE tenant_id=1000 AND"
                        + " id=?",
                manifestId,
                jobId);
        input.put("desiredGeneration", "g-next");
        try (var scope = context("1000")) {
            for (String status :
                    List.of("QUEUED", "RUNNING", "VALIDATING", "RETRY_WAIT", "CANCEL_REQUESTED")) {
                persistSnapshots(status);
                assertTrue(jobs.rebuildPending("1000", manifestId, "g-next"), status);
                assertTrue(jobs.rebuildPending("1000", manifestId, "g-current"), status);
                assertTrue(jobs.rebuildPending("1000", manifestId, null), status);
                assertFalse(jobs.rebuildPending("1000", manifestId, "g-unassigned"));
                assertFalse(jobs.rebuildPending("1000", next(), null));
            }
            input.remove("desiredGeneration");
            persistSnapshots("RUNNING");
            assertTrue(jobs.rebuildPending("1000", manifestId, "g-current"));
            assertFalse(jobs.rebuildPending("1000", manifestId, "g-next"));
            for (String status : List.of("SUCCEEDED", "FAILED", "CANCELLED", "SUPERSEDED")) {
                persistSnapshots(status);
                assertFalse(jobs.rebuildPending("1000", manifestId, null), status);
            }
        }
        persistSnapshots("RUNNING");
        try (var scope = context("1001")) {
            assertFalse(jobs.rebuildPending("1001", manifestId, null));
        }
    }

    @Test
    void liveLeaseCannotAuthorizeAfterCurrentJobReplacementOrDeletionInRealKnowledgeSql()
            throws Exception {
        seedDurableVersion();
        try (var scope = context("1000")) {
            var documents = realDocuments();
            var resources =
                    new IngestionResourcesApplicationService(
                            documents,
                            mock(KnowledgeControlRepository.class),
                            mock(ManifestRepository.class),
                            (tenant, member, kb, capability) -> {
                                throw new AssertionError(
                                        "Service context must not bypass learner member"
                                                + " authorization");
                            },
                            mock(KnowledgeAssignmentGateway.class),
                            () -> id(next()),
                            durableJson,
                            mock(ManifestJobGateway.class),
                            mock(KbMembershipRepository.class));
            var gateway =
                    new KnowledgeIngestionAdapter(
                            resources,
                            mock(DocumentOperations.class),
                            mock(ManifestImport.class),
                            mock(BuildActivation.class),
                            new IngestionJson(durableJson));
            var application =
                    new IngestionApplicationService(
                            mock(FileUploadRepository.class),
                            jobs,
                            gateway,
                            mock(IngestionObjectStore.class),
                            mock(IngestionIdempotency.class),
                            mock(IngestionOutbox.class),
                            () -> id(next()),
                            Clock.fixed(now, ZoneOffset.UTC),
                            new IngestionJson(durableJson),
                            bucket());
            tx.executeWithoutResult(
                    ignored ->
                            documents.attachCurrentJob(
                                    id("1000"), id(documentId), id(versionId), id(jobId)));
            assertTrue(assigned(application));
            var replacement = jobs.find("1000", jobId);
            replacement.id = next();
            replacement.rowVersion = 1;
            replacement.idempotencyKey = "ingestion-replacement-" + replacement.id;
            additionalJobs.add(replacement.id);
            tx.executeWithoutResult(
                    ignored -> {
                        jobs.insert(replacement);
                        documents.attachCurrentJob(
                                id("1000"), id(documentId), id(versionId), id(replacement.id));
                    });
            assertEquals("RUNNING", jobs.find("1000", jobId).status);
            assertTrue(jobs.find("1000", jobId).leaseExpiresAt.isAfter(now));
            assertFalse(assigned(application));
            tx.executeWithoutResult(
                    ignored ->
                            documents.attachCurrentJob(
                                    id("1000"), id(documentId), id(versionId), id(jobId)));
            for (String status : List.of("DELETING", "DELETED")) {
                jdbc.update(
                        "UPDATE document_versions SET processing_status=? WHERE tenant_id=1000 AND"
                                + " id=?",
                        status,
                        versionId);
                assertFalse(assigned(application), status);
            }
            jdbc.update(
                    "UPDATE document_versions SET processing_status='PROCESSING' WHERE"
                            + " tenant_id=1000 AND id=?",
                    versionId);
            for (String state : List.of("DELETING", "DELETED")) {
                jdbc.update(
                        "UPDATE documents SET state=? WHERE tenant_id=1000 AND id=?",
                        state,
                        documentId);
                assertFalse(assigned(application), state);
            }
        }
    }

    @Test
    void realS3MaterializationPersistsPinnedReferencesAndResumesAfterAnImmutablePut() {
        seedDurableVersion();
        var store = realArtifacts(false);
        try (var scope = context("1000")) {
            var service = artifacts(store);
            // Seed VALIDATING to test validation persistence only, never invoke or bypass H4 CAS.
            // Simulate a process failure after the immutable object exists but before DB
            // publication.
            IngestionRebuildStore interrupted =
                    (snapshot, result) -> {
                        store.materialize(snapshot, result);
                        throw new IllegalStateException(
                                "MATERIALIZATION_INTERRUPTED_BEFORE_DB_PUBLICATION");
                    };
            var interruption =
                    assertThrows(
                            IllegalStateException.class,
                            () ->
                                    artifacts(interrupted)
                                            .materializeRebuildArtifacts(
                                                    ExecutionContexts.current(), id(jobId)));
            assertEquals(
                    "MATERIALIZATION_INTERRUPTED_BEFORE_DB_PUBLICATION", interruption.getMessage());
            assertFalse(
                    json().object(jobs.find("1000", jobId).inputSnapshotJson)
                            .has("rebuildArtifacts"));
            service.materializeRebuildArtifacts(ExecutionContexts.current(), id(jobId));
            var persisted = json().object(jobs.find("1000", jobId).inputSnapshotJson);
            var reference = persisted.path("rebuildArtifacts").path("chunkArtifact");
            assertTrue(
                    reference.path("objectKey").asText().startsWith(prefix() + "chunks/rebuild-"));
            assertTrue(reference.path("versionId").isTextual());
            byte[] bytes =
                    objectReader.read(
                            reference.path("objectKey").asText(),
                            reference.path("versionId").asText(),
                            1024 * 1024);
            assertEquals(S3Signer.sha256(bytes), reference.path("sha256").asText());
            assertEquals(1, new String(bytes, StandardCharsets.UTF_8).lines().count());
            service.materializeRebuildArtifacts(ExecutionContexts.current(), id(jobId));
            var replayed =
                    json().object(jobs.find("1000", jobId).inputSnapshotJson)
                            .path("rebuildArtifacts");
            assertEquals(persisted.path("rebuildArtifacts"), replayed);
            jdbc.update(
                    "UPDATE ingest_jobs SET status='SUCCEEDED',worker_id=NULL,lease_expires_at=NULL"
                            + " WHERE tenant_id=1000 AND id=?",
                    jobId);
            var recovered = artifacts(store);
            var result =
                    tx.execute(
                            ignored ->
                                    recovered.requireRebuildArtifacts(
                                            ExecutionContexts.current(),
                                            id(versionId),
                                            id(manifestId)));
            assertEquals(replayed, json().object(result));
            assertThrows(
                    BusinessException.class,
                    () ->
                            tx.execute(
                                    ignored ->
                                            recovered.requireRebuildArtifacts(
                                                    ExecutionContexts.current(),
                                                    id(versionId),
                                                    id(next()))));
        }
    }

    @Test
    void declaredChunkHashCannotSubstituteForActualS3Bytes() {
        seedDurableVersion();
        var store = realArtifacts(true);
        try (var scope = context("1000")) {
            var failure =
                    assertThrows(
                            BusinessException.class,
                            () ->
                                    artifacts(store)
                                            .materializeRebuildArtifacts(
                                                    ExecutionContexts.current(), id(jobId)));
            assertEquals(ErrorCode.EVIDENCE_INVALID, failure.code());
            assertFalse(
                    json().object(jobs.find("1000", jobId).inputSnapshotJson)
                            .has("rebuildArtifacts"));
        }
    }

    @Test
    void cancellationAfterRealObjectWritePreventsDurableReferencePublication() {
        seedDurableVersion();
        var store = realArtifacts(false);
        try (var scope = context("1000")) {
            IngestionRebuildStore racing =
                    (before, result) -> {
                        String references = store.materialize(before, result);
                        tx.executeWithoutResult(
                                ignored -> jobs.cancelDocuments("1000", List.of(documentId)));
                        return references;
                    };
            assertThrows(
                    BusinessException.class,
                    () ->
                            artifacts(racing)
                                    .materializeRebuildArtifacts(
                                            ExecutionContexts.current(), id(jobId)));
            var cancelled = jobs.find("1000", jobId);
            assertEquals("CANCEL_REQUESTED", cancelled.status);
            assertEquals(8, cancelled.fencingToken);
            assertFalse(json().object(cancelled.inputSnapshotJson).has("rebuildArtifacts"));
        }
    }

    private void seedDurableVersion() {
        fileId = next();
        versionId = next();
        manifestId = next();
        buildId = next();
        chunkId = next();
        String sourceSha = S3Signer.sha256(originalBytes);
        String originalKey = "originals/1000/" + fileId + "/source-" + sourceSha;
        jdbc.update(
                "INSERT INTO"
                    + " file_objects(id,tenant_id,kb_id,uploaded_by,bucket,object_key,object_version,original_name,declared_mime,detected_mime,expected_size,actual_size,sha256,status,upload_expires_at,idempotency_key)"
                    + " VALUES"
                    + " (?,1000,?,1301,?,?,'fixture-source','source.txt','text/plain','text/plain',?,?,?,'VERIFIED',?,?)",
                fileId,
                kbId,
                bucket(),
                originalKey,
                originalBytes.length,
                originalBytes.length,
                sourceSha,
                Timestamp.from(now.plusSeconds(300)),
                "ingestion-file-" + fileId);
        jdbc.update(
                "INSERT INTO"
                    + " document_versions(id,tenant_id,document_id,file_object_id,version_no,processing_status,parser_profile,chunk_profile,source_sha256)"
                    + " VALUES (?,1000,?,?,1,'PROCESSING','parser-v1','chunk-v1',?)",
                versionId,
                documentId,
                fileId,
                sourceSha);
        jdbc.update(
                "UPDATE ingest_jobs SET version_id=? WHERE tenant_id=1000 AND id=?",
                versionId,
                jobId);
        jdbc.update(
                "INSERT INTO"
                    + " document_manifests(id,tenant_id,version_id,job_id,attempt,fencing_token,status,manifest_object_key,manifest_sha256,content_signature,parser_signature,chunk_signature,chunk_count,imported_chunk_count,index_targets_json)"
                    + " VALUES"
                    + " (?,1000,?,?,2,7,'STAGING',?,?,?,'parser-v1','chunk-v1',1,0,JSON_OBJECT('schemaVersion',1))",
                manifestId,
                versionId,
                jobId,
                prefix() + "manifest",
                "a".repeat(64),
                "b".repeat(64));
        input =
                json().fresh()
                        .put("tenantId", "1000")
                        .put("kbId", kbId)
                        .put("documentId", documentId)
                        .put("versionId", versionId)
                        .put("jobId", jobId)
                        .put("jobType", "INGEST")
                        .put("attempt", 2)
                        .put("fencingToken", 7)
                        .put("manifestId", manifestId)
                        .put("parserSignature", "parser-v1")
                        .put("chunkSignature", "chunk-v1")
                        .put("sourceSha256", sourceSha)
                        .put("artifactsWriteScope", prefix());
        input.set(
                "source",
                json().fresh()
                        .put("bucket", bucket())
                        .put("objectKey", originalKey)
                        .put("versionId", "fixture-source")
                        .put("sha256", sourceSha)
                        .put("byteLength", originalBytes.length));
        input.putArray("chunkIds").add(chunkId);
        var allocation =
                input.putArray("indexBuildAllocations")
                        .addObject()
                        .put("generation", "g-current")
                        .put("indexBuildId", buildId)
                        .put("embeddingSignature", "c".repeat(64))
                        .put("dimension", 32)
                        .put("modelProfileId", "5000")
                        .put("profileRevision", 3)
                        .put("physicalIndexRef", "kb_chunks_gcurrent");
        completion = input.deepCopy();
        completion
                .put("chunkCount", 1)
                .put("sourceByteLength", originalBytes.length)
                .put("manifestSha256", "a".repeat(64));
        completion.set(
                "manifestObject",
                durableJson
                        .createObjectNode()
                        .put("objectKey", prefix() + "manifest")
                        .put("versionId", "fixture-manifest")
                        .put("sha256", "a".repeat(64))
                        .put("byteLength", 1));
        completion
                .putArray("readyIndexBuilds")
                .add(
                        allocation
                                .deepCopy()
                                .put("expectedChunks", 1)
                                .put("indexedChunks", 1)
                                .put("checksum", "d".repeat(64)));
        completion.putArray("callIds");
        persistSnapshots("RUNNING");
    }

    private VerifiedRebuildArtifactStore realArtifacts(boolean incorrectChunkHash) {
        objectReader = storage("S3_ACCESS_KEY_ID", "S3_SECRET_ACCESS_KEY");
        objectWriter = storage("S3_WORKER_ACCESS_KEY_ID", "S3_WORKER_SECRET_ACCESS_KEY");
        var original =
                put(input.path("source").path("objectKey").asText(), originalBytes, "text/plain");
        ((ObjectNode) input.path("source")).put("versionId", version(original));
        jdbc.update(
                "UPDATE file_objects SET object_version=? WHERE tenant_id=1000 AND id=?",
                version(original),
                fileId);
        String content = "durable artifact text";
        var chunk =
                json().fresh()
                        .put("tenantId", "1000")
                        .put("kbId", kbId)
                        .put("documentId", documentId)
                        .put("versionId", versionId)
                        .put("manifestId", manifestId)
                        .put("chunkId", chunkId)
                        .put("chunkOrdinal", 0)
                        .put("content", content)
                        .put(
                                "contentSha256",
                                S3Signer.sha256(content.getBytes(StandardCharsets.UTF_8)))
                        .put("tokenCount", 6)
                        .put("charStart", 0)
                        .put("charEnd", content.length())
                        .put("pageStart", 1)
                        .put("pageEnd", 1)
                        .putNull("headingPath")
                        .put("blockType", "PARAGRAPH")
                        .put("sourceQuality", "NORMAL");
        var anchor =
                chunk.putObject("anchor")
                        .put("schemaVersion", 1)
                        .put("kind", "PDF_PAGE")
                        .put("startChar", 0)
                        .put("endChar", content.length())
                        .put("pageStart", 1)
                        .put("pageEnd", 1)
                        .put("blockType", "PARAGRAPH")
                        .putNull("tableRowStart")
                        .putNull("tableRowEnd");
        anchor.putArray("headingPath");
        byte[] ndjson = (chunk.toString() + "\n").getBytes(StandardCharsets.UTF_8);
        var chunkObject = put(prefix() + "chunks/0000.ndjson", ndjson, "application/x-ndjson");
        // Track the deterministic aggregate even if the test fails between PUT and DB commit.
        objectKeys.add(prefix() + "chunks/rebuild-" + S3Signer.sha256(ndjson) + ".ndjson");
        var manifest = input.deepCopy();
        manifest.remove(
                List.of(
                        "source",
                        "sourceSha256",
                        "chunkIds",
                        "indexBuildAllocations",
                        "jobType",
                        "artifactsWriteScope"));
        manifest.put("sourceSha256", S3Signer.sha256(originalBytes))
                .put("chunkCount", 1)
                .put("contentSignature", S3Signer.sha256(ndjson))
                .put(
                        "normalizedTextSha256",
                        S3Signer.sha256(content.getBytes(StandardCharsets.UTF_8)))
                .put("createdAt", now.toString());
        manifest.putArray("chunkFiles")
                .addObject()
                .put("objectKey", chunkObject.objectKey())
                .put("sha256", incorrectChunkHash ? "0".repeat(64) : chunkObject.sha256())
                .put("chunkCount", 1);
        var stats =
                manifest.putObject("processingStats")
                        .put("sourceBytes", originalBytes.length)
                        .put("normalizedCharacters", content.length())
                        .put("pageCount", 1);
        stats.putArray("warnings");
        var build = input.path("indexBuildAllocations").get(0).deepCopy();
        ((ObjectNode) build)
                .remove(List.of("modelProfileId", "profileRevision", "physicalIndexRef"));
        manifest.putArray("indexBuilds").add(build);
        var manifestObject =
                put(
                        prefix() + "manifest",
                        manifest.toString().getBytes(StandardCharsets.UTF_8),
                        "application/json");
        completion.set("manifestObject", reference(manifestObject));
        completion.put("manifestSha256", manifestObject.sha256());
        jdbc.update(
                "UPDATE document_manifests SET manifest_sha256=? WHERE tenant_id=1000 AND id=?",
                manifestObject.sha256(),
                manifestId);
        persistSnapshots("VALIDATING");
        jdbc.update(
                "UPDATE ingest_jobs SET worker_id='java-validator:integration',lease_expires_at=?"
                        + " WHERE tenant_id=1000 AND id=?",
                Timestamp.from(now.plusSeconds(300)),
                jobId);
        return new VerifiedRebuildArtifactStore(objectReader, objectWriter, bucket(), durableJson);
    }

    private org.mybatis.spring.SqlSessionTemplate realKnowledgeSession() throws Exception {
        var config = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(org.apache.ibatis.session.LocalCacheScope.STATEMENT);
        config.setLogImpl(org.apache.ibatis.logging.nologging.NoLoggingImpl.class);
        var factory = new com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setPlugins(
                com.zhuxing.cskb.platform.infrastructure.tenant.TenantSqlPlugins.create());
        factory.setMapperLocations(
                new org.springframework.core.io.support.PathMatchingResourcePatternResolver()
                        .getResources("classpath*:mapper/knowledge/*.xml"));
        return new org.mybatis.spring.SqlSessionTemplate(
                java.util.Objects.requireNonNull(factory.getObject()));
    }

    private MybatisDocumentRepository realDocuments() throws Exception {
        var session = realKnowledgeSession();
        return new MybatisDocumentRepository(
                session.getMapper(DocumentMapper.class),
                session.getMapper(DocumentVersionMapper.class),
                session.getMapper(DocumentChunkMapper.class));
    }

    private IngestionArtifactsApplicationService artifacts(IngestionRebuildStore store) {
        return new IngestionArtifactsApplicationService(
                new MybatisFileUploadRepository(sql.getMapper(FileUploadMapper.class)),
                jobs,
                mock(IngestionObjectStore.class),
                json(),
                Clock.fixed(now, ZoneOffset.UTC),
                store,
                tx);
    }

    private boolean assigned(IngestionApplicationService application) {
        return Boolean.TRUE.equals(
                tx.execute(
                        ignored ->
                                application.assignedEmbeddingProfile(
                                        ExecutionContexts.current().tenant(),
                                        id(jobId),
                                        id("5000"),
                                        3,
                                        "c".repeat(64))));
    }

    private void persistSnapshots(String status) {
        jdbc.update(
                "UPDATE ingest_jobs SET status=?,input_snapshot_json=?,result_summary_json=? WHERE"
                        + " tenant_id=1000 AND id=?",
                status,
                input.toString(),
                completion.toString(),
                jobId);
    }

    private IngestionJson json() {
        return new IngestionJson(durableJson);
    }

    private ResourceId id(String value) {
        return new ResourceId(value);
    }

    private String prefix() {
        return "artifacts/1000/" + versionId + "/" + manifestId + "/";
    }

    private String bucket() {
        return System.getenv().getOrDefault("S3_BUCKET", "cskb-local");
    }

    private String version(ObjectStorage.StoredObject object) {
        return object.versionId() == null ? "null" : object.versionId();
    }

    private S3ObjectStorage storage(String access, String secret) {
        return new S3ObjectStorage(
                new S3Signer(
                        java.net.URI.create(required("S3_ENDPOINT_URL")),
                        required("S3_BUCKET"),
                        "us-east-1",
                        required(access),
                        required(secret),
                        Clock.systemUTC()));
    }

    private String required(String name) {
        var value = System.getenv(name);
        if (value == null || value.isBlank())
            throw new IllegalStateException("REAL_SERVICE_CONFIGURATION_REQUIRED:" + name);
        return value;
    }

    private ObjectStorage.StoredObject put(String key, byte[] bytes, String mime) {
        objectKeys.add(key);
        return objectWriter.putImmutable(key, bytes, mime);
    }

    private ObjectNode reference(ObjectStorage.StoredObject object) {
        return durableJson
                .createObjectNode()
                .put("objectKey", object.objectKey())
                .put("versionId", version(object))
                .put("sha256", object.sha256())
                .put("byteLength", object.byteLength());
    }

    @AfterEach
    void removeDurableVersionAndRealObjectsBeforeBaseCleanup() {
        try {
            if (objectWriter != null) {
                RuntimeException cleanupFailure = null;
                for (String key : objectKeys) {
                    try {
                        objectWriter.deleteAllVersions(key);
                    } catch (RuntimeException failure) {
                        if (cleanupFailure == null) cleanupFailure = failure;
                        else cleanupFailure.addSuppressed(failure);
                    }
                }
                if (cleanupFailure != null) throw cleanupFailure;
            }
        } finally {
            if (versionId != null) {
                jdbc.update(
                        "UPDATE document_versions SET current_job_id=NULL,active_manifest_id=NULL"
                                + " WHERE tenant_id=1000 AND id=?",
                        versionId);
                jdbc.update(
                        "UPDATE ingest_jobs SET manifest_id=NULL WHERE tenant_id=1000 AND id=?",
                        jobId);
                for (String extra : additionalJobs)
                    jdbc.update("DELETE FROM ingest_jobs WHERE tenant_id=1000 AND id=?", extra);
                jdbc.update(
                        "DELETE FROM document_manifests WHERE tenant_id=1000 AND id=?", manifestId);
                jdbc.update(
                        "UPDATE ingest_jobs SET version_id=NULL WHERE tenant_id=1000 AND id=?",
                        jobId);
                jdbc.update(
                        "DELETE FROM document_versions WHERE tenant_id=1000 AND id=?", versionId);
                jdbc.update("DELETE FROM file_objects WHERE tenant_id=1000 AND id=?", fileId);
            }
        }
    }
}
