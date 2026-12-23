package com.zhuxing.cskb.boot.knowledge;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.knowledge.api.KnowledgeDeletion;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.PageRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

/**
 * Selected by the parent MySQL harness; no H1/H2/H5 implementation or production authorization
 * bypass.
 */
class KnowledgePersistenceMySqlIT extends KnowledgeMySqlFixture {
    @Test
    void dualWriteControlAndCutoverCasUseActualTenantControlStatements() {
        var controlMapper =
                sql.getMapper(
                        com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper
                                .KnowledgeControlMapper.class);
        var repository =
                new com.zhuxing.cskb.knowledge.infrastructure.persistence.repository
                        .MybatisKnowledgeControlRepository(controlMapper);
        String targetGeneration = "knowledge-it-next";
        try (var scope = context()) {
            var initial = repository.control(tenant, false);
            assertEquals(GENERATION, initial.generation());
            assertEquals(profile, initial.profileId());
            assertEquals(2, repository.coverage(tenant, GENERATION, SHA, 3).total());
            assertEquals(2, repository.coverage(tenant, GENERATION, SHA, 3).ready());
            assertEquals(0, repository.coverage(tenant, GENERATION, "b".repeat(64), 3).ready());
            tx.executeWithoutResult(
                    ignored -> {
                        var locked = repository.control(tenant, true);
                        repository.target(tenant, targetGeneration, locked.configRevision());
                    });
            assertEquals(targetGeneration, repository.control(tenant, false).targetGeneration());
            assertEquals(
                    initial.configRevision(), repository.control(tenant, false).configRevision());
            assertEquals(2, repository.published(tenant, targetGeneration, null, 100).size());
            assertEquals(0, repository.coverage(tenant, targetGeneration, SHA, 3).ready());
            var stale =
                    new com.zhuxing.cskb.knowledge.domain.repository.KnowledgeControlRepository
                            .Control(
                            initial.generation(),
                            targetGeneration,
                            initial.profileId(),
                            initial.configRevision(),
                            initial.contentEpoch() + 1,
                            initial.status());
            assertEquals(
                    ErrorCode.VERSION_CONFLICT,
                    assertThrows(
                                    BusinessException.class,
                                    () ->
                                            tx.executeWithoutResult(
                                                    ignored ->
                                                            repository.switchActive(
                                                                    tenant,
                                                                    stale,
                                                                    targetGeneration,
                                                                    profile,
                                                                    GENERATION)))
                            .code());
            assertEquals(GENERATION, repository.control(tenant, false).generation());
            tx.executeWithoutResult(
                    ignored -> {
                        repository.control(tenant, true);
                        for (var a : List.of(current, neighbour)) {
                            var value = build(next(), a.manifestId(), a.jobId(), targetGeneration);
                            builds.insert(tenant, value);
                            builds.activate(tenant, value);
                        }
                    });
            assertEquals(2, repository.coverage(tenant, targetGeneration, SHA, 3).ready());
            assertTrue(repository.published(tenant, targetGeneration, null, 100).isEmpty());
            var expected = repository.control(tenant, false);
            tx.executeWithoutResult(
                    ignored ->
                            repository.switchActive(
                                    tenant, expected, targetGeneration, profile, GENERATION));
            var switched = repository.control(tenant, false);
            assertEquals(targetGeneration, switched.generation());
            assertEquals(GENERATION, switched.targetGeneration());
            assertEquals(profile, switched.profileId());
            assertEquals(expected.configRevision() + 1, switched.configRevision());
            assertEquals(expected.contentEpoch() + 1, switched.contentEpoch());
            assertEquals(
                    ErrorCode.VERSION_CONFLICT,
                    assertThrows(
                                    BusinessException.class,
                                    () ->
                                            tx.executeWithoutResult(
                                                    ignored ->
                                                            repository.switchActive(
                                                                    tenant,
                                                                    expected,
                                                                    targetGeneration,
                                                                    profile,
                                                                    GENERATION)))
                            .code());
            assertEquals(
                    ErrorCode.VERSION_CONFLICT,
                    assertThrows(
                                    BusinessException.class,
                                    () ->
                                            tx.executeWithoutResult(
                                                    ignored ->
                                                            repository.target(
                                                                    tenant,
                                                                    null,
                                                                    expected.configRevision())))
                            .code());
            tx.executeWithoutResult(
                    ignored -> repository.target(tenant, null, switched.configRevision()));
            assertNull(repository.control(tenant, false).targetGeneration());
            var foreign = next();
            var controlRow = controlMapper.control(tenant.value(), false);
            for (Runnable operation :
                    List.<Runnable>of(
                            () -> controlMapper.control(foreign.value(), true),
                            () ->
                                    controlMapper.target(
                                            foreign.value(),
                                            targetGeneration,
                                            switched.configRevision()),
                            () ->
                                    controlMapper.switchActive(
                                            foreign.value(),
                                            controlRow,
                                            GENERATION,
                                            profile.value(),
                                            targetGeneration))) {
                Throwable failure = assertThrows(RuntimeException.class, operation::run);
                while (failure.getCause() != null) failure = failure.getCause();
                assertEquals("TENANT_CONTROL_SCOPE_MISMATCH", failure.getMessage());
            }
        }
    }

    @Test
    void historicalEvidenceAllowsFormerPublicationButChecksEveryTupleAndCurrentAcl() {
        var evidence =
                new com.zhuxing.cskb.knowledge.application.service
                        .PublishedEvidenceApplicationService(
                        documents,
                        builds,
                        (t, m, k, capability) -> {
                            assertEquals(tenant, t);
                            assertEquals(member, m);
                            assertEquals(kb, k);
                            return com.zhuxing.cskb.knowledge.api.KbAccess.EDITOR;
                        });
        var old =
                new com.zhuxing.cskb.knowledge.api.PublishedEvidence.Candidate(
                        kb,
                        document,
                        historical.versionId(),
                        historical.manifestId(),
                        historical.buildId(),
                        historical.chunkId());
        var neighbourSource =
                new com.zhuxing.cskb.knowledge.api.PublishedEvidence.Candidate(
                        kb,
                        neighbourDocument,
                        neighbour.versionId(),
                        neighbour.manifestId(),
                        neighbour.buildId(),
                        neighbour.chunkId());
        try (var scope = context()) {
            // The persisted full turn_sources list is supplied by conversation, including uncited
            // sources.
            var full = evidence.authorizeHistorical(tenant, member, List.of(old, neighbourSource));
            assertEquals(2, full.size());
            assertEquals("old private text", full.getFirst().content());
            var forged =
                    new com.zhuxing.cskb.knowledge.api.PublishedEvidence.Candidate(
                            kb,
                            document,
                            historical.versionId(),
                            historical.manifestId(),
                            neighbour.buildId(),
                            historical.chunkId());
            assertTrue(evidence.authorizeHistorical(tenant, member, List.of(forged)).isEmpty());
            deletion.replayBlock(
                    tenant, KnowledgeDeletion.Scope.DOCUMENT, neighbourDocument, next());
            assertEquals(
                    List.of(old),
                    evidence
                            .authorizeHistorical(tenant, member, List.of(old, neighbourSource))
                            .stream()
                            .map(e -> e.source())
                            .toList());
            jdbc.update(
                    "DELETE FROM kb_members WHERE tenant_id=? AND kb_id=? AND member_id=?",
                    tenant.value(),
                    kb.value(),
                    member.value());
            assertTrue(evidence.authorizeHistorical(tenant, member, List.of(old)).isEmpty());
            var denied =
                    new com.zhuxing.cskb.knowledge.application.service
                            .PublishedEvidenceApplicationService(
                            documents,
                            builds,
                            (t, m, k, capability) -> {
                                throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
                            });
            assertEquals(
                    ErrorCode.RESOURCE_UNAVAILABLE,
                    assertThrows(
                                    BusinessException.class,
                                    () -> denied.authorizeHistorical(tenant, member, List.of(old)))
                            .code());
        }
    }

    @Test
    void committedDocumentVersionsManifestChunkAndBuildRoundTripThroughProductionXml() {
        try (var scope = context()) {
            var doc = documents.document(tenant, document, false);
            assertEquals("ACTIVE", doc.state());
            assertEquals(current.versionId(), doc.publishedVersionId());
            assertEquals(3, doc.nextVersionNo());
            var version = documents.version(tenant, document, current.versionId(), false);
            assertEquals(current.fileId(), version.fileObjectId());
            assertEquals(current.manifestId(), version.activeManifestId());
            assertEquals("INDEX_READY", version.processingStatus());
            assertEquals(version, documents.versionForFile(tenant, kb, current.fileId()));
            var upper = documents.versionUpper(tenant, document, null);
            var versions =
                    documents.versions(
                            tenant,
                            document,
                            null,
                            new PageRequest(null, null, upper.createdAt(), upper.id().value(), 20));
            assertEquals(2, versions.size());
            assertEquals(
                    new HashSet<>(List.of(current.versionId(), unpublished.versionId())),
                    new HashSet<>(versions.stream().map(v -> v.id()).toList()));
            var chunkUpper = documents.chunkUpper(tenant, current.manifestId());
            var chunks =
                    documents.chunks(
                            tenant,
                            current.manifestId(),
                            new PageRequest(
                                    null,
                                    null,
                                    chunkUpper.createdAt(),
                                    chunkUpper.id().value(),
                                    20));
            assertEquals(1, chunks.size());
            assertEquals("authoritative MySQL text", chunks.getFirst().content());
            assertEquals("ACTIVE", manifests.find(tenant, current.manifestId(), false).status());
            assertTrue(builds.active(tenant, current.manifestId(), GENERATION));
            assertFalse(builds.active(tenant, current.manifestId(), OLD_GENERATION));
        }
    }

    @Test
    void archiveRestoreCasAndTransactionRollbackPersistOnlyTheWinningWrite() {
        try (var scope = context()) {
            var original = documents.document(tenant, document, false);
            tx.executeWithoutResult(
                    ignored -> documents.change(tenant, member, original, "archived", "ARCHIVED"));
            var archived = documents.document(tenant, document, false);
            assertEquals("ARCHIVED", archived.state());
            assertEquals(original.rowVersion() + 1, archived.rowVersion());
            assertEquals(original.publishedVersionId(), archived.publishedVersionId());
            var stale =
                    assertThrows(
                            BusinessException.class,
                            () ->
                                    tx.executeWithoutResult(
                                            ignored ->
                                                    documents.change(
                                                            tenant, member, original, "stale",
                                                            "ACTIVE")));
            assertEquals(ErrorCode.VERSION_CONFLICT, stale.code());
            assertThrows(
                    IllegalStateException.class,
                    () ->
                            tx.executeWithoutResult(
                                    ignored -> {
                                        documents.tenant(tenant, true);
                                        documents.lockKnowledgeBase(tenant, kb);
                                        documents.change(
                                                tenant, member, archived, "rolled back", "ACTIVE");
                                        documents.bumpEpochs(tenant);
                                        throw new IllegalStateException(
                                                "ROLLBACK_KNOWLEDGE_FIXTURE");
                                    }));
            assertEquals(archived, documents.document(tenant, document, false));
            tx.executeWithoutResult(
                    ignored -> documents.change(tenant, member, archived, "restored", "ACTIVE"));
            assertEquals("ACTIVE", documents.document(tenant, document, false).state());
        }
    }

    @Test
    void failureInTheSecondChunkBatchRollsBackTheFirstBatch() {
        try (var scope = context()) {
            var values =
                    new ArrayList<com.zhuxing.cskb.knowledge.domain.model.DocumentData.Chunk>();
            for (int ordinal = 1; ordinal <= 100; ordinal++) {
                values.add(chunk(next(), current, ordinal, "uncommitted chunk"));
            }
            values.add(chunk(current.chunkId(), current, 0, "duplicate final chunk"));
            assertThrows(
                    org.springframework.dao.DataIntegrityViolationException.class,
                    () ->
                            tx.executeWithoutResult(
                                    ignored -> manifests.insertChunks(tenant, values)));
            assertEquals(1, manifests.countChunks(tenant, current.manifestId()));
            assertEquals(
                    1,
                    jdbc.queryForObject(
                            "SELECT COUNT(*) FROM document_chunks WHERE tenant_id=? AND"
                                    + " manifest_id=?",
                            Integer.class,
                            tenant.value(),
                            current.manifestId().value()));
        }
    }

    @Test
    void snapshotContainsEveryHistoricalVersionFileManifestBuildAndArtifact() {
        try (var scope = context()) {
            var snapshot =
                    deletion.replayBlock(
                            tenant, KnowledgeDeletion.Scope.DOCUMENT, document, next());
            assertEquals(List.of(document), snapshot.documentIds());
            assertEquals(
                    new HashSet<>(List.of(current.versionId(), unpublished.versionId())),
                    new HashSet<>(snapshot.versionIds()));
            assertEquals(
                    new HashSet<>(List.of(current.fileId(), unpublished.fileId())),
                    new HashSet<>(snapshot.fileObjectIds()));
            assertEquals(
                    new HashSet<>(
                            List.of(
                                    historical.buildId(),
                                    current.buildId(),
                                    unpublished.buildId(),
                                    oldGenerationBuild)),
                    new HashSet<>(snapshot.builds().stream().map(b -> b.indexBuildId()).toList()));
            var expectedKeys = new HashSet<String>();
            for (var a : List.of(historical, current, unpublished)) {
                expectedKeys.add(a.prefix() + "manifest.json");
                expectedKeys.add(a.prefix() + "normalized");
                expectedKeys.add(a.prefix() + "chunks/part.json");
            }
            assertEquals(expectedKeys, new HashSet<>(snapshot.artifactKeys()));
            assertEquals("ACTIVE", documents.document(tenant, neighbourDocument, false).state());
        }
    }

    @Test
    void trustedReplayBlocksAlreadyDeletingResourceAndLateRestoredBuildWithoutOriginalActor() {
        var request = next();
        try (var scope = context()) {
            deletion.replayBlock(tenant, KnowledgeDeletion.Scope.DOCUMENT, document, request);
            // Simulate rows from a restored backup/late writer while the document already says
            // DELETING.
            jdbc.update(
                    "UPDATE document_versions SET processing_status='PROCESSING' WHERE tenant_id=?"
                            + " AND id=?",
                    tenant.value(),
                    unpublished.versionId().value());
            tx.executeWithoutResult(
                    ignored ->
                            addArtifact(
                                    document,
                                    unpublished.versionId(),
                                    unpublished.fileId(),
                                    2,
                                    "late restored text"));
            jdbc.update(
                    "UPDATE documents SET published_version_id=? WHERE tenant_id=? AND id=?",
                    unpublished.versionId().value(),
                    tenant.value(),
                    document.value());
            jdbc.update("UPDATE tenants SET status='SUSPENDED' WHERE id=?", tenant.value());
            jdbc.update(
                    "UPDATE tenant_members SET status='DISABLED' WHERE tenant_id=? AND id=?",
                    tenant.value(),
                    member.value());
        }
        try (var scope = context(tenant, null)) {
            long before =
                    jdbc.queryForObject(
                            "SELECT content_epoch FROM tenants WHERE id=?",
                            Long.class,
                            tenant.value());
            var replay =
                    deletion.replayBlock(
                            tenant, KnowledgeDeletion.Scope.DOCUMENT, document, request);
            assertEquals(5, replay.builds().size());
            assertNull(documents.document(tenant, document, false).publishedVersionId());
            assertEquals(
                    request.value(),
                    deletionRepository
                            .control(
                                    tenant,
                                    com.zhuxing.cskb.knowledge.domain.model.KnowledgeDeletionData
                                            .Scope.DOCUMENT,
                                    document,
                                    false)
                            .deletionRequestId());
            assertEquals(
                    0,
                    jdbc.queryForObject(
                            "SELECT COUNT(*) FROM index_builds WHERE tenant_id=? AND manifest_id IN"
                                + " (SELECT id FROM document_manifests WHERE tenant_id=? AND"
                                + " version_id IN (?,?)) AND (status<>'DELETING' OR active_slot IS"
                                + " NOT NULL)",
                            Integer.class,
                            tenant.value(),
                            tenant.value(),
                            current.versionId().value(),
                            unpublished.versionId().value()));
            assertTrue(
                    jdbc.queryForObject(
                                    "SELECT content_epoch FROM tenants WHERE id=?",
                                    Long.class,
                                    tenant.value())
                            > before);
            assertEquals(
                    2,
                    auditedActions.stream().filter("DOCUMENT_DELETION_REPLAYED"::equals).count());
        }
    }

    @Test
    void maskVerificationDetectsResidualsBeforeTombstoneAndPreservesInventory() {
        try (var scope = context()) {
            var snapshot =
                    deletion.replayBlock(
                            tenant, KnowledgeDeletion.Scope.DOCUMENT, document, next());
            assertFalse(deletion.verifyMasked(tenant, KnowledgeDeletion.Scope.DOCUMENT, document));
            assertEquals(
                    ErrorCode.VERSION_CONFLICT,
                    assertThrows(
                                    BusinessException.class,
                                    () ->
                                            deletion.tombstone(
                                                    tenant,
                                                    KnowledgeDeletion.Scope.DOCUMENT,
                                                    document))
                            .code());
            deletion.maskOwnedContent(tenant, KnowledgeDeletion.Scope.DOCUMENT, document);
            assertTrue(deletion.verifyMasked(tenant, KnowledgeDeletion.Scope.DOCUMENT, document));
            jdbc.update(
                    "UPDATE document_chunks SET heading_path='late residual' WHERE tenant_id=? AND"
                            + " id=?",
                    tenant.value(),
                    historical.chunkId().value());
            assertFalse(deletion.verifyMasked(tenant, KnowledgeDeletion.Scope.DOCUMENT, document));
            deletion.maskOwnedContent(tenant, KnowledgeDeletion.Scope.DOCUMENT, document);
            deletion.tombstone(tenant, KnowledgeDeletion.Scope.DOCUMENT, document);
            deletion.tombstone(tenant, KnowledgeDeletion.Scope.DOCUMENT, document);
            assertTrue(deletion.verifyMasked(tenant, KnowledgeDeletion.Scope.DOCUMENT, document));
            assertEquals("DELETED", documents.document(tenant, document, false).state());
            assertNull(documents.version(tenant, document, current.versionId(), false));
            assertEquals(
                    snapshot,
                    deletion.snapshot(tenant, KnowledgeDeletion.Scope.DOCUMENT, document));
            assertEquals(
                    3,
                    jdbc.queryForObject(
                            "SELECT COUNT(*) FROM document_chunks WHERE tenant_id=? AND"
                                    + " document_id=? AND content='' AND heading_path IS NULL AND"
                                    + " token_count=0 AND JSON_LENGTH(anchor_json)=1",
                            Integer.class,
                            tenant.value(),
                            document.value()));
            assertEquals(
                    "neighbour MySQL text",
                    jdbc.queryForObject(
                            "SELECT content FROM document_chunks WHERE tenant_id=? AND id=?",
                            String.class,
                            tenant.value(),
                            neighbour.chunkId().value()));
        }
    }

    @Test
    void knowledgeBaseReplayMasksAndTombstonesAllDocuments() {
        try (var scope = context()) {
            var snapshot =
                    deletion.replayBlock(
                            tenant, KnowledgeDeletion.Scope.KNOWLEDGE_BASE, kb, next());
            assertEquals(
                    new HashSet<>(List.of(document, neighbourDocument)),
                    new HashSet<>(snapshot.documentIds()));
            assertEquals(5, snapshot.builds().size());
            assertNull(documents.document(tenant, neighbourDocument, false).publishedVersionId());
            deletion.maskOwnedContent(tenant, KnowledgeDeletion.Scope.KNOWLEDGE_BASE, kb);
            assertTrue(deletion.verifyMasked(tenant, KnowledgeDeletion.Scope.KNOWLEDGE_BASE, kb));
            deletion.tombstone(tenant, KnowledgeDeletion.Scope.KNOWLEDGE_BASE, kb);
            assertEquals(
                    "DELETED",
                    jdbc.queryForObject(
                            "SELECT status FROM knowledge_bases WHERE tenant_id=? AND id=?",
                            String.class,
                            tenant.value(),
                            kb.value()));
            assertEquals(
                    "[deleted]",
                    jdbc.queryForObject(
                            "SELECT name FROM knowledge_bases WHERE tenant_id=? AND id=?",
                            String.class,
                            tenant.value(),
                            kb.value()));
            assertEquals("DELETED", documents.document(tenant, neighbourDocument, false).state());
        }
    }

    @Test
    void wrongTenantAndMissingContextAreRejectedByRepositoryAndActualTenantPlugin() {
        var foreign = next();
        try (var scope = context()) {
            assertThrows(
                    IllegalStateException.class,
                    () -> documents.document(foreign, document, false));
            assertThrows(
                    IllegalStateException.class,
                    () ->
                            deletion.replayBlock(
                                    foreign, KnowledgeDeletion.Scope.DOCUMENT, document, next()));
            var tenantError =
                    assertThrows(
                            RuntimeException.class, () -> documentMapper.tenant(foreign.value()));
            Throwable cause = tenantError;
            while (cause.getCause() != null) cause = cause.getCause();
            assertEquals("TENANT_CONTROL_SCOPE_MISMATCH", cause.getMessage());
            assertNull(documentMapper.find(foreign.value(), document.value()));
        }
        try (var scope = context(foreign, null)) {
            assertNull(documentMapper.find(tenant.value(), document.value()));
            assertNull(
                    versionMapper.find(
                            tenant.value(), document.value(), current.versionId().value()));
        }
        assertThrows(
                RuntimeException.class,
                () -> documentMapper.find(tenant.value(), document.value()));
        assertEquals(
                "ACTIVE",
                jdbc.queryForObject(
                        "SELECT state FROM documents WHERE tenant_id=? AND id=?",
                        String.class,
                        tenant.value(),
                        document.value()));
    }

    @Test
    void tenantThenKnowledgeBaseLocksBlockASecondConnectionUntilCommit() throws Exception {
        var attempted = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor();
                var scope = context()) {
            var pending =
                    tx.execute(
                            ignored -> {
                                documents.tenant(tenant, true);
                                documents.lockKnowledgeBase(tenant, kb);
                                var second =
                                        pool.submit(
                                                () -> {
                                                    try (var other = context()) {
                                                        return tx.execute(
                                                                status -> {
                                                                    attempted.countDown();
                                                                    documents.tenant(tenant, true);
                                                                    documents.lockKnowledgeBase(
                                                                            tenant, kb);
                                                                    return documents
                                                                            .document(
                                                                                    tenant,
                                                                                    document, true)
                                                                            .id();
                                                                });
                                                    }
                                                });
                                try {
                                    assertTrue(attempted.await(5, TimeUnit.SECONDS));
                                    assertThrows(
                                            TimeoutException.class,
                                            () -> second.get(200, TimeUnit.MILLISECONDS));
                                } catch (InterruptedException error) {
                                    Thread.currentThread().interrupt();
                                    throw new IllegalStateException(error);
                                }
                                return second;
                            });
            assertNotNull(pending);
            assertEquals(document, pending.get(5, TimeUnit.SECONDS));
        }
    }
}
