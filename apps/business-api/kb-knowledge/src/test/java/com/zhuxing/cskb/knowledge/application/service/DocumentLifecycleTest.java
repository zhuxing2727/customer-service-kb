package com.zhuxing.cskb.knowledge.application.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.*;
import com.zhuxing.cskb.knowledge.application.gateway.*;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData;
import com.zhuxing.cskb.knowledge.domain.policy.PublishPolicy;
import com.zhuxing.cskb.knowledge.domain.repository.*;
import java.time.Clock;
import java.time.Instant;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DocumentLifecycleTest {
    private final ResourceId t = new ResourceId("1"),
            m = new ResourceId("2"),
            kb = new ResourceId("3"),
            d = new ResourceId("4"),
            v = new ResourceId("5"),
            file = new ResourceId("6");
    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final ManifestRepository manifests = mock(ManifestRepository.class);
    private final IndexBuildRepository builds = mock(IndexBuildRepository.class);
    private final EvidenceAuthorization auth = mock(EvidenceAuthorization.class);
    private final DocumentMutationGateway mutations = mock(DocumentMutationGateway.class);
    private final DocumentFileGateway files = mock(DocumentFileGateway.class);
    private DocumentApplicationService service;
    private final DocumentData.TenantState tenant =
            new DocumentData.TenantState("g1", null, 1, 1, false);

    private DocumentData.Document document(String state, ResourceId published, long row) {
        return new DocumentData.Document(d, kb, "Title", state, published, row, 2, Instant.EPOCH);
    }

    private DocumentData.Version version() {
        return new DocumentData.Version(
                v,
                d,
                file,
                1,
                "STORED",
                null,
                null,
                "parser-v1",
                "chunk-v1",
                "a".repeat(64),
                null,
                null,
                null,
                Instant.EPOCH);
    }

    @BeforeEach
    void setup() {
        service =
                new DocumentApplicationService(
                        documents,
                        manifests,
                        builds,
                        auth,
                        files,
                        mutations,
                        mock(DocumentCursorGateway.class),
                        new PublishPolicy(),
                        mock(IdGenerator.class),
                        Clock.systemUTC());
        when(documents.tenant(t, false)).thenReturn(tenant);
        when(documents.tenant(t, true)).thenReturn(tenant);
    }

    @Test
    void viewerCannotSeeDraftOrItsVersionIds() {
        when(documents.document(t, d, false)).thenReturn(document("DRAFT", null, 2));
        when(auth.requireKbRole(t, m, kb, KbCapability.READ)).thenReturn(KbAccess.VIEWER);
        assertEquals(
                ErrorCode.RESOURCE_UNAVAILABLE,
                assertThrows(BusinessException.class, () -> service.detail(t, m, d)).code());
        verifyNoInteractions(manifests, files);
    }

    @Test
    void viewerCannotFetchPreviousVersionByGuessingItsId() {
        when(documents.document(t, d, false)).thenReturn(document("ACTIVE", v, 2));
        when(auth.requireKbRole(t, m, kb, KbCapability.READ)).thenReturn(KbAccess.VIEWER);
        var previous = new ResourceId("99");
        assertThrows(BusinessException.class, () -> service.version(t, m, d, previous));
        verify(documents, never()).version(any(), any(), any(), anyBoolean());
        verifyNoInteractions(files);
    }

    @Test
    void staleDocumentVersionNeverChangesEpochOrAudit() {
        var doc = document("DRAFT", null, 2);
        when(documents.document(t, d, false)).thenReturn(doc);
        when(documents.document(t, d, true)).thenReturn(doc);
        assertEquals(
                ErrorCode.VERSION_CONFLICT,
                assertThrows(
                                BusinessException.class,
                                () ->
                                        service.change(
                                                t,
                                                m,
                                                d,
                                                new DocumentOperations.Change("Changed", null, 1)))
                        .code());
        verify(documents, never()).change(any(), any(), any(), any(), any());
        verify(documents, never()).bumpEpochs(any());
        verifyNoInteractions(mutations);
    }

    @Test
    void archiveRetainsPublishedIdentityButInvalidatesVisibility() {
        var original = document("ACTIVE", v, 2);
        var archived = document("ARCHIVED", v, 3);
        when(documents.document(t, d, false)).thenReturn(original, archived);
        when(documents.document(t, d, true)).thenReturn(original);
        var result = service.change(t, m, d, new DocumentOperations.Change(null, "ARCHIVED", 2));
        assertEquals("ARCHIVED", result.state());
        assertEquals(v, result.publishedVersionId());
        var order = inOrder(documents, mutations);
        order.verify(documents).tenant(t, true);
        order.verify(documents).document(t, d, false);
        order.verify(documents).lockKnowledgeBase(t, kb);
        order.verify(documents).document(t, d, true);
        order.verify(documents).change(t, m, original, "Title", "ARCHIVED");
        order.verify(documents).bumpEpochs(t);
        order.verify(mutations).changed(t, m, d, "DOCUMENT_ARCHIVED");
    }

    @Test
    void incompleteStoredVersionCannotChangePublishedPointer() {
        var doc = document("DRAFT", null, 2);
        when(documents.document(t, d, false)).thenReturn(doc);
        when(documents.document(t, d, true)).thenReturn(doc);
        when(documents.version(t, d, v, true)).thenReturn(version());
        when(mutations.publication(eq(t), eq(m), eq(d), eq(v), eq(2L), eq("publish-key"), any()))
                .thenAnswer(call -> call.<Supplier<ResourceId>>getArgument(6).get());
        var rejected =
                assertThrows(
                                BusinessException.class,
                                () -> service.publish(t, m, d, v, 2, "publish-key"))
                        .code();
        assertTrue(
                java.util.Set.of(
                                ErrorCode.EVIDENCE_INVALID,
                                ErrorCode.VERSION_CONFLICT,
                                ErrorCode.RESOURCE_UNAVAILABLE)
                        .contains(rejected));
        verify(documents, never()).publish(any(), any(), any(), any());
        verify(documents, never()).bumpEpochs(any());
    }

    @Test
    void validOlderCandidatePublishesBeforeEpochAndAuditWhileRetainingLockOrder() {
        var manifestId = new ResourceId("7");
        var oldPublished = new ResourceId("8");
        var original = document("ARCHIVED", oldPublished, 2);
        var published = document("ACTIVE", v, 3);
        var ready =
                new DocumentData.Version(
                        v,
                        d,
                        file,
                        1,
                        "INDEX_READY",
                        manifestId,
                        null,
                        "parser-v1",
                        "chunk-v1",
                        "a".repeat(64),
                        1,
                        1,
                        null,
                        Instant.EPOCH);
        var manifest =
                new DocumentData.Manifest(
                        manifestId,
                        v,
                        new ResourceId("9"),
                        1,
                        1,
                        "ACTIVE",
                        "artifacts/fixture",
                        "a".repeat(64),
                        "b".repeat(64),
                        "parser-v1",
                        "chunk-v1",
                        1,
                        1,
                        "{\"schemaVersion\":1}");
        when(documents.document(t, d, false)).thenReturn(original, published);
        when(documents.document(t, d, true)).thenReturn(original);
        when(documents.version(t, d, v, true)).thenReturn(ready);
        when(documents.version(t, d, v, false)).thenReturn(ready);
        when(manifests.find(t, manifestId, true)).thenReturn(manifest);
        when(builds.active(t, manifestId, "g1")).thenReturn(true);
        when(mutations.publication(eq(t), eq(m), eq(d), eq(v), eq(2L), eq("publish-key"), any()))
                .thenAnswer(call -> call.<Supplier<ResourceId>>getArgument(6).get());

        var result = service.publish(t, m, d, v, 2, "publish-key");

        assertEquals(v, result.versionId());
        assertEquals(3, result.rowVersion());
        var order = inOrder(documents, manifests, builds, mutations);
        order.verify(documents).tenant(t, true);
        order.verify(documents).document(t, d, false);
        order.verify(documents).lockKnowledgeBase(t, kb);
        order.verify(documents).document(t, d, true);
        order.verify(documents).version(t, d, v, true);
        order.verify(manifests).find(t, manifestId, true);
        order.verify(builds).active(t, manifestId, "g1");
        order.verify(documents).publish(t, m, original, v);
        order.verify(documents).bumpEpochs(t);
        order.verify(mutations).changed(t, m, d, "DOCUMENT_PUBLISHED");
    }

    @Test
    void repeatVerifiedUploadReusesDurableVersionWithoutAllocating() {
        var doc = document("DRAFT", null, 2);
        when(documents.document(t, d, false)).thenReturn(doc);
        when(documents.versionForFile(t, kb, file)).thenReturn(version());
        var result =
                service.registerUploadedVersion(
                        new DocumentOperations.RegisterUpload(
                                t, m, kb, file, d, null, "a".repeat(64), "parser-v1", "chunk-v1"));
        assertEquals(v, result.versionId());
        assertEquals(1, result.versionNo());
        verify(documents, never()).insertVersion(any(), any(), any());
        verify(documents, never()).advanceVersion(any(), any(), any());
    }

    @Test
    void h1DenialCannotBeBypassedBySupplyingAValidFile() {
        doThrow(new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE))
                .when(auth)
                .requireKbRole(t, m, kb, KbCapability.EDIT);
        assertThrows(
                BusinessException.class,
                () ->
                        service.registerUploadedVersion(
                                new DocumentOperations.RegisterUpload(
                                        t,
                                        m,
                                        kb,
                                        file,
                                        null,
                                        "Title",
                                        "a".repeat(64),
                                        "parser-v1",
                                        "chunk-v1")));
        verifyNoInteractions(files);
        verify(documents, never()).insertDocument(any(), any(), any());
    }
}
