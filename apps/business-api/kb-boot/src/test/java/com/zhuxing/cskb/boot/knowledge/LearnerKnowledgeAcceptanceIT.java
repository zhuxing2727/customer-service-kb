package com.zhuxing.cskb.boot.knowledge;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import com.zhuxing.cskb.knowledge.domain.policy.PublishPolicy;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.IndexBuildMapper.CandidateTuple;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.KbMemberMapper;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Explicit knowledge acceptance, excluded by default Surefire *Test patterns. Valid authorization,
 * publication and evidence controls must succeed before their negative cases can establish denial.
 */
class LearnerKnowledgeAcceptanceIT {
    @Nested
    class H1 extends KnowledgeMySqlFixture {
        @Test
        void authorizationRetainsExplicitTenantKnowledgeBaseAndMemberScope() {
            try (var scope = context()) {
                var mapper = sql.getMapper(KbMemberMapper.class);
                assertEquals(
                        "EDITOR",
                        mapper.findActiveRoleForAuthorization(
                                tenant.value(), member.value(), kb.value()));
                assertNull(
                        mapper.findActiveRoleForAuthorization(
                                tenant.value(), next().value(), kb.value()));
                assertNull(
                        mapper.findActiveRoleForAuthorization(
                                tenant.value(), member.value(), next().value()));
            }
            var foreignTenant = next();
            try (var scope = context(foreignTenant, member)) {
                assertNull(
                        sql.getMapper(KbMemberMapper.class)
                                .findActiveRoleForAuthorization(
                                        foreignTenant.value(), member.value(), kb.value()));
            }
        }

        @ParameterizedTest(name = "H1 deny {0}")
        @ValueSource(
                strings = {"suspended-tenant", "disabled-member", "archived-kb", "revoked-grant"})
        void previouslyAuthorizedMemberLosesAccessImmediately(String rule) {
            try (var scope = context()) {
                var mapper = sql.getMapper(KbMemberMapper.class);
                assertEquals(
                        "EDITOR",
                        mapper.findActiveRoleForAuthorization(
                                tenant.value(), member.value(), kb.value()));
                switch (rule) {
                    case "suspended-tenant" ->
                            jdbc.update(
                                    "UPDATE tenants SET status='SUSPENDED' WHERE id=?",
                                    tenant.value());
                    case "disabled-member" ->
                            jdbc.update(
                                    "UPDATE tenant_members SET status='DISABLED' WHERE tenant_id=?"
                                            + " AND id=?",
                                    tenant.value(),
                                    member.value());
                    case "archived-kb" ->
                            jdbc.update(
                                    "UPDATE knowledge_bases SET status='ARCHIVED' WHERE tenant_id=?"
                                            + " AND id=?",
                                    tenant.value(),
                                    kb.value());
                    case "revoked-grant" ->
                            jdbc.update(
                                    "DELETE FROM kb_members WHERE tenant_id=? AND kb_id=? AND"
                                            + " member_id=?",
                                    tenant.value(),
                                    kb.value(),
                                    member.value());
                    default -> throw new AssertionError(rule);
                }
                assertNull(
                        mapper.findActiveRoleForAuthorization(
                                tenant.value(), member.value(), kb.value()));
            }
        }

        @Test
        void roleChangeIsReadFromCurrentGrant() {
            try (var scope = context()) {
                var mapper = sql.getMapper(KbMemberMapper.class);
                assertEquals(
                        "EDITOR",
                        mapper.findActiveRoleForAuthorization(
                                tenant.value(), member.value(), kb.value()));
                jdbc.update(
                        "UPDATE kb_members SET kb_role='VIEWER' WHERE tenant_id=? AND kb_id=? AND"
                                + " member_id=?",
                        tenant.value(),
                        kb.value(),
                        member.value());
                assertEquals(
                        "VIEWER",
                        mapper.findActiveRoleForAuthorization(
                                tenant.value(), member.value(), kb.value()));
            }
        }
    }

    @Nested
    class H2 {
        private final PublishPolicy policy = new PublishPolicy();
        private final ResourceId documentId = new ResourceId("7101");
        private final ResourceId candidateId = new ResourceId("7201");
        private final ResourceId manifestId = new ResourceId("7301");
        private final Instant time = Instant.parse("2026-12-07T00:00:00Z");

        private Document document(String state, ResourceId published) {
            return new Document(
                    documentId,
                    new ResourceId("7001"),
                    "candidate fixture",
                    state,
                    published,
                    7,
                    4,
                    time);
        }

        private Version version(ResourceId owner, String status, ResourceId activeManifest) {
            return version(owner, status, activeManifest, 1);
        }

        private Version version(
                ResourceId owner, String status, ResourceId activeManifest, Integer chunkCount) {
            return new Version(
                    candidateId,
                    owner,
                    new ResourceId("7401"),
                    1,
                    status,
                    activeManifest,
                    new ResourceId("7501"),
                    "parser",
                    "chunk",
                    "a".repeat(64),
                    1,
                    chunkCount,
                    null,
                    time);
        }

        private Manifest manifest(ResourceId owner, String state, int imported) {
            return new Manifest(
                    manifestId,
                    owner,
                    new ResourceId("7501"),
                    1,
                    1,
                    state,
                    "artifacts/fixture",
                    "a".repeat(64),
                    "b".repeat(64),
                    "parser",
                    "chunk",
                    1,
                    imported,
                    "{\"schemaVersion\":1}");
        }

        private void check(
                Document document,
                Version version,
                Manifest manifest,
                TenantState tenant,
                boolean currentReady,
                boolean targetReady,
                boolean degraded,
                long expected) {
            policy.requirePublishable(
                    document,
                    version,
                    manifest,
                    tenant,
                    currentReady,
                    targetReady,
                    degraded,
                    expected);
        }

        @ParameterizedTest(name = "H2 legal publication from {0}")
        @ValueSource(strings = {"DRAFT", "ACTIVE", "ARCHIVED"})
        void legalRequestedCandidateCanPublishIncludingExplicitRollbackToOlderVersion(
                String state) {
            // Candidate versionNo=1, nextVersionNo=4 and publishedVersionId=7202 are deliberate.
            // Authorization applies to the requested candidate, not just the previously published
            // one.
            assertDoesNotThrow(
                    () ->
                            check(
                                    document(
                                            state,
                                            state.equals("DRAFT") ? null : new ResourceId("7202")),
                                    version(documentId, "INDEX_READY", manifestId),
                                    manifest(candidateId, "ACTIVE", 1),
                                    new TenantState("g1", null, 1, 1, false),
                                    true,
                                    true,
                                    false,
                                    7));
        }

        @Test
        void validCandidateWithBothMigrationGenerationsReadyCanPublish() {
            assertDoesNotThrow(
                    () ->
                            check(
                                    document("ACTIVE", new ResourceId("7202")),
                                    version(documentId, "INDEX_READY", manifestId),
                                    manifest(candidateId, "ACTIVE", 1),
                                    new TenantState("g1", "g2", 1, 1, false),
                                    true,
                                    true,
                                    false,
                                    7));
        }

        @Test
        void targetReadinessIsNotRequiredWhenNoMigrationTargetExists() {
            assertDoesNotThrow(
                    () ->
                            check(
                                    document("DRAFT", null),
                                    version(documentId, "INDEX_READY", manifestId),
                                    manifest(candidateId, "ACTIVE", 1),
                                    new TenantState("g1", null, 1, 1, false),
                                    true,
                                    false,
                                    false,
                                    7));
        }

        @Test
        void missingOrMismatchedVersionChunkCountIsRejected() {
            for (Integer count : new Integer[] {null, 0, 2}) {
                assertEquals(
                        ErrorCode.EVIDENCE_INVALID,
                        assertThrows(
                                        BusinessException.class,
                                        () ->
                                                check(
                                                        document("DRAFT", null),
                                                        version(
                                                                documentId,
                                                                "INDEX_READY",
                                                                manifestId,
                                                                count),
                                                        manifest(candidateId, "ACTIVE", 1),
                                                        new TenantState("g1", null, 1, 1, false),
                                                        true,
                                                        false,
                                                        false,
                                                        7))
                                .code());
            }
        }

        @Test
        void staleExpectedRowVersionAndFrozenTenantReturnTheirContractErrors() {
            var d = document("ACTIVE", new ResourceId("7202"));
            var v = version(documentId, "INDEX_READY", manifestId);
            var m = manifest(candidateId, "ACTIVE", 1);
            var normal = new TenantState("g1", null, 1, 1, false);
            assertEquals(
                    ErrorCode.VERSION_CONFLICT,
                    assertThrows(
                                    BusinessException.class,
                                    () -> check(d, v, m, normal, true, true, false, 6))
                            .code());
            assertEquals(
                    ErrorCode.VERSION_CONFLICT,
                    assertThrows(
                                    BusinessException.class,
                                    () -> check(d, v, m, normal, true, true, false, 8))
                            .code());
            assertEquals(
                    ErrorCode.MIGRATION_FROZEN,
                    assertThrows(
                                    BusinessException.class,
                                    () ->
                                            check(
                                                    d,
                                                    v,
                                                    m,
                                                    new TenantState("g1", "g2", 1, 1, true),
                                                    true,
                                                    true,
                                                    false,
                                                    7))
                            .code());
        }

        @ParameterizedTest(name = "H2 reject {0}")
        @ValueSource(
                strings = {
                    "foreign-document-version",
                    "foreign-version-manifest",
                    "wrong-active-manifest",
                    "missing-manifest",
                    "staging-manifest",
                    "retired-manifest",
                    "partial-manifest",
                    "stored-version",
                    "processing-version",
                    "failed-version",
                    "deleting-version",
                    "deleted-version",
                    "deleting-document",
                    "deleted-document",
                    "missing-current-generation",
                    "missing-target-generation",
                    "degraded-quality"
                })
        void invalidRequestedCandidateIsRejectedForBusinessReason(String rule) {
            var d = document("ACTIVE", new ResourceId("7202"));
            var v = version(documentId, "INDEX_READY", manifestId);
            Manifest m = manifest(candidateId, "ACTIVE", 1);
            var t = new TenantState("g1", "g2", 1, 1, false);
            switch (rule) {
                case "foreign-document-version" ->
                        v = version(new ResourceId("7199"), "INDEX_READY", manifestId);
                case "foreign-version-manifest" ->
                        m = manifest(new ResourceId("7299"), "ACTIVE", 1);
                case "wrong-active-manifest" ->
                        v = version(documentId, "INDEX_READY", new ResourceId("7399"));
                case "missing-manifest" -> m = null;
                case "staging-manifest" -> m = manifest(candidateId, "STAGING", 1);
                case "retired-manifest" -> m = manifest(candidateId, "RETIRED", 1);
                case "partial-manifest" -> m = manifest(candidateId, "ACTIVE", 0);
                case "stored-version",
                                "processing-version",
                                "failed-version",
                                "deleting-version",
                                "deleted-version" ->
                        v =
                                version(
                                        documentId,
                                        rule.substring(0, rule.indexOf('-'))
                                                .toUpperCase(java.util.Locale.ROOT),
                                        manifestId);
                case "deleting-document", "deleted-document" ->
                        d =
                                document(
                                        rule.substring(0, rule.indexOf('-'))
                                                .toUpperCase(java.util.Locale.ROOT),
                                        new ResourceId("7202"));
                default -> {}
            }
            var selectedDocument = d;
            var selectedVersion = v;
            var selectedManifest = m;
            var rejected =
                    assertThrows(
                            BusinessException.class,
                            () ->
                                    check(
                                            selectedDocument,
                                            selectedVersion,
                                            selectedManifest,
                                            t,
                                            !rule.equals("missing-current-generation"),
                                            !rule.equals("missing-target-generation"),
                                            rule.equals("degraded-quality"),
                                            7));
            if (rule.equals("foreign-document-version")
                    || rule.equals("foreign-version-manifest")) {
                assertEquals(ErrorCode.RESOURCE_UNAVAILABLE, rejected.code());
            } else {
                assertTrue(
                        Set.of(
                                        ErrorCode.VERSION_CONFLICT,
                                        ErrorCode.EVIDENCE_INVALID,
                                        ErrorCode.RESOURCE_UNAVAILABLE)
                                .contains(rejected.code()),
                        "A blanket FEATURE_DISABLED denial does not satisfy the learner rule: "
                                + rule);
            }
        }
    }

    @Nested
    class H5 extends KnowledgeMySqlFixture {
        private CandidateTuple tuple(Artifact a) {
            return new CandidateTuple(
                    kb.value(),
                    a.documentId().value(),
                    a.versionId().value(),
                    a.manifestId().value(),
                    a.buildId().value(),
                    a.chunkId().value());
        }

        private List<
                        com.zhuxing.cskb.knowledge.infrastructure.persistence.entity
                                .DocumentChunkEntity>
                query(String generation, CandidateTuple... tuples) {
            return buildMapper.authoritativeCandidates(
                    tenant.value(), member.value(), generation, List.of(tuples));
        }

        private void requireValidControl() {
            var rows = query(GENERATION, tuple(current));
            assertEquals(
                    1,
                    rows.size(),
                    "H5 must grant a valid current tuple; empty fail-closed results must fail"
                            + " acceptance");
            assertEquals(current.chunkId().value(), rows.getFirst().getId());
            assertEquals("authoritative MySQL text", rows.getFirst().getContent());
            assertEquals(SHA, rows.getFirst().getContentSha256());
            assertEquals(current.buildId().value(), rows.getFirst().getIndexBuildId());
            assertEquals(1, rows.getFirst().getPageStart());
        }

        @Test
        void validCurrentCandidateAndIndependentlyAuthorizedNeighbourReturnPrimaryDatabaseText() {
            try (var scope = context()) {
                requireValidControl();
                var rows = query(GENERATION, tuple(current), tuple(neighbour));
                assertEquals(
                        Set.of(current.chunkId().value(), neighbour.chunkId().value()),
                        rows.stream()
                                .map(r -> r.getId())
                                .collect(java.util.stream.Collectors.toSet()));
            }
        }

        @Test
        void forgedBuildChunkGenerationAndMixedCandidateTuplesAreRejected() {
            try (var scope = context()) {
                requireValidControl();
                var valid = tuple(current);
                assertTrue(query(OLD_GENERATION, valid).isEmpty());
                assertTrue(
                        query(
                                        GENERATION,
                                        new CandidateTuple(
                                                valid.kbId(),
                                                valid.documentId(),
                                                valid.versionId(),
                                                valid.manifestId(),
                                                neighbour.buildId().value(),
                                                valid.chunkId()))
                                .isEmpty());
                assertTrue(
                        query(
                                        GENERATION,
                                        new CandidateTuple(
                                                valid.kbId(),
                                                valid.documentId(),
                                                valid.versionId(),
                                                valid.manifestId(),
                                                valid.indexBuildId(),
                                                neighbour.chunkId().value()))
                                .isEmpty());
                var mixedA =
                        new CandidateTuple(
                                valid.kbId(),
                                valid.documentId(),
                                valid.versionId(),
                                valid.manifestId(),
                                neighbour.buildId().value(),
                                valid.chunkId());
                var other = tuple(neighbour);
                var mixedB =
                        new CandidateTuple(
                                other.kbId(),
                                other.documentId(),
                                other.versionId(),
                                other.manifestId(),
                                valid.indexBuildId(),
                                other.chunkId());
                assertTrue(
                        query(GENERATION, mixedA, mixedB).isEmpty(),
                        "Independent IN lists must never grant mixed tuples");
                assertTrue(query(GENERATION, tuple(historical), tuple(unpublished)).isEmpty());
                var allowed = query(GENERATION, valid, mixedA, mixedB);
                assertEquals(
                        List.of(current.chunkId().value()),
                        allowed.stream().map(r -> r.getId()).toList());
            }
        }

        @ParameterizedTest(name = "H5 reject after {0}")
        @ValueSource(
                strings = {
                    "retired-build",
                    "wrong-build-generation",
                    "wrong-signature",
                    "wrong-dimension",
                    "incomplete-build",
                    "wrong-build-count",
                    "missing-checksum",
                    "inactive-manifest",
                    "partial-manifest",
                    "stale-manifest-pointer",
                    "stale-published-pointer",
                    "ready-build",
                    "deleting-version",
                    "deleted-version",
                    "archived-document",
                    "deleting-document",
                    "archived-kb",
                    "disabled-member",
                    "revoked-kb-member",
                    "suspended-tenant"
                })
        void previouslyValidCandidateIsDeniedWhenAuthoritativeStateChanges(String rule) {
            try (var scope = context()) {
                requireValidControl();
                String t = tenant.value();
                switch (rule) {
                    case "ready-build" ->
                            jdbc.update(
                                    "UPDATE index_builds SET status='READY',active_slot=NULL WHERE"
                                            + " tenant_id=? AND id=?",
                                    t,
                                    current.buildId().value());
                    case "deleting-version", "deleted-version" ->
                            jdbc.update(
                                    "UPDATE document_versions SET processing_status=? WHERE"
                                            + " tenant_id=? AND id=?",
                                    rule.equals("deleting-version") ? "DELETING" : "DELETED",
                                    t,
                                    current.versionId().value());
                    case "retired-build" ->
                            jdbc.update(
                                    "UPDATE index_builds SET status='RETIRED',active_slot=NULL"
                                            + " WHERE tenant_id=? AND id=?",
                                    t,
                                    current.buildId().value());
                    case "wrong-build-generation" ->
                            jdbc.update(
                                    "UPDATE index_builds SET generation='forged-generation' WHERE"
                                            + " tenant_id=? AND id=?",
                                    t,
                                    current.buildId().value());
                    case "wrong-signature" ->
                            jdbc.update(
                                    "UPDATE index_builds SET embedding_signature=? WHERE"
                                            + " tenant_id=? AND id=?",
                                    "b".repeat(64),
                                    t,
                                    current.buildId().value());
                    case "wrong-dimension" ->
                            jdbc.update(
                                    "UPDATE index_builds SET dimension=2 WHERE tenant_id=? AND"
                                            + " id=?",
                                    t,
                                    current.buildId().value());
                    case "incomplete-build" ->
                            jdbc.update(
                                    "UPDATE index_builds SET indexed_chunks=0 WHERE tenant_id=? AND"
                                            + " id=?",
                                    t,
                                    current.buildId().value());
                    case "wrong-build-count" ->
                            jdbc.update(
                                    "UPDATE index_builds SET expected_chunks=2,indexed_chunks=2"
                                            + " WHERE tenant_id=? AND id=?",
                                    t,
                                    current.buildId().value());
                    case "missing-checksum" ->
                            jdbc.update(
                                    "UPDATE index_builds SET checksum=NULL WHERE tenant_id=? AND"
                                            + " id=?",
                                    t,
                                    current.buildId().value());
                    case "inactive-manifest" ->
                            jdbc.update(
                                    "UPDATE document_manifests SET status='VALIDATED' WHERE"
                                            + " tenant_id=? AND id=?",
                                    t,
                                    current.manifestId().value());
                    case "partial-manifest" ->
                            jdbc.update(
                                    "UPDATE document_manifests SET imported_chunk_count=0 WHERE"
                                            + " tenant_id=? AND id=?",
                                    t,
                                    current.manifestId().value());
                    case "stale-manifest-pointer" ->
                            jdbc.update(
                                    "UPDATE document_versions SET active_manifest_id=? WHERE"
                                            + " tenant_id=? AND id=?",
                                    historical.manifestId().value(),
                                    t,
                                    current.versionId().value());
                    case "stale-published-pointer" ->
                            jdbc.update(
                                    "UPDATE documents SET published_version_id=? WHERE tenant_id=?"
                                            + " AND id=?",
                                    unpublished.versionId().value(),
                                    t,
                                    document.value());
                    case "archived-document" ->
                            jdbc.update(
                                    "UPDATE documents SET state='ARCHIVED' WHERE tenant_id=? AND"
                                            + " id=?",
                                    t,
                                    document.value());
                    case "deleting-document" ->
                            jdbc.update(
                                    "UPDATE documents SET state='DELETING' WHERE tenant_id=? AND"
                                            + " id=?",
                                    t,
                                    document.value());
                    case "archived-kb" ->
                            jdbc.update(
                                    "UPDATE knowledge_bases SET status='ARCHIVED' WHERE tenant_id=?"
                                            + " AND id=?",
                                    t,
                                    kb.value());
                    case "disabled-member" ->
                            jdbc.update(
                                    "UPDATE tenant_members SET status='DISABLED' WHERE tenant_id=?"
                                            + " AND id=?",
                                    t,
                                    member.value());
                    case "revoked-kb-member" ->
                            jdbc.update(
                                    "DELETE FROM kb_members WHERE tenant_id=? AND kb_id=? AND"
                                            + " member_id=?",
                                    t,
                                    kb.value(),
                                    member.value());
                    case "suspended-tenant" ->
                            jdbc.update("UPDATE tenants SET status='SUSPENDED' WHERE id=?", t);
                    default -> throw new AssertionError(rule);
                }
                assertTrue(query(GENERATION, tuple(current)).isEmpty(), rule);
            }
        }
    }
}
