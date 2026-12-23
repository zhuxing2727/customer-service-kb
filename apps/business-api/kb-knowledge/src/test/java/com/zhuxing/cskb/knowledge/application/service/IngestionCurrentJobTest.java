package com.zhuxing.cskb.knowledge.application.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.RequestContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.KbCapability;
import com.zhuxing.cskb.knowledge.application.gateway.EvidenceAuthorization;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeAssignmentGateway;
import com.zhuxing.cskb.knowledge.application.gateway.ManifestJobGateway;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.Document;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.TenantState;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.Version;
import com.zhuxing.cskb.knowledge.domain.repository.DocumentRepository;
import com.zhuxing.cskb.knowledge.domain.repository.KbMembershipRepository;
import com.zhuxing.cskb.knowledge.domain.repository.KnowledgeControlRepository;
import com.zhuxing.cskb.knowledge.domain.repository.ManifestRepository;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IngestionCurrentJobTest {
    private final ResourceId tenant = new ResourceId("1");
    private final ResourceId member = new ResourceId("2");
    private final ResourceId kb = new ResourceId("3");
    private final ResourceId documentId = new ResourceId("4");
    private final ResourceId versionId = new ResourceId("5");
    private final ResourceId jobId = new ResourceId("6");
    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final KbMembershipRepository memberships = mock(KbMembershipRepository.class);
    private final EvidenceAuthorization authorization = mock(EvidenceAuthorization.class);
    private final IngestionResourcesApplicationService service =
            new IngestionResourcesApplicationService(
                    documents,
                    mock(KnowledgeControlRepository.class),
                    mock(ManifestRepository.class),
                    authorization,
                    mock(KnowledgeAssignmentGateway.class),
                    mock(IdGenerator.class),
                    new ObjectMapper(),
                    mock(ManifestJobGateway.class),
                    memberships);
    private final ExecutionContext context =
            new ExecutionContext(
                    new RequestContext(
                            "knowledge-current-job",
                            "1".repeat(32),
                            "2".repeat(16),
                            RequestContext.Origin.JOB),
                    new TenantContext(tenant, member));

    @BeforeEach
    void setup() {
        when(documents.tenant(tenant, true)).thenReturn(new TenantState("g1", null, 1, 1, false));
        when(documents.document(tenant, documentId, false)).thenReturn(document("ACTIVE"));
        when(documents.document(tenant, documentId, true)).thenReturn(document("ACTIVE"));
        when(memberships.lockActiveMember(tenant, member)).thenReturn(true);
        when(documents.version(tenant, documentId, versionId, true))
                .thenReturn(version("PROCESSING", jobId));
    }

    @Test
    void currentJobAcquiresMemberBeforeDocumentAndVersionLocks() {
        service.requireCurrentJob(context, documentId, versionId, jobId);
        var order = inOrder(documents, memberships, authorization);
        order.verify(documents).tenant(tenant, true);
        order.verify(documents).document(tenant, documentId, false);
        order.verify(documents).lockKnowledgeBase(tenant, kb);
        order.verify(memberships).lockActiveMember(tenant, member);
        order.verify(authorization).requireKbRole(tenant, member, kb, KbCapability.EDIT);
        order.verify(documents).document(tenant, documentId, true);
        order.verify(documents).version(tenant, documentId, versionId, true);
    }

    @Test
    void replacedJobAndDeletedOrMissingVersionAreRejected() {
        for (var value :
                new Version[] {
                    version("PROCESSING", new ResourceId("7")),
                    version("DELETING", jobId),
                    version("DELETED", jobId),
                    null
                }) {
            when(documents.version(tenant, documentId, versionId, true)).thenReturn(value);
            assertEquals(
                    ErrorCode.EVIDENCE_INVALID,
                    assertThrows(
                                    BusinessException.class,
                                    () ->
                                            service.requireCurrentJob(
                                                    context, documentId, versionId, jobId))
                            .code());
        }
    }

    @Test
    void disabledMemberAndH1DenialStopBeforeDocumentLock() {
        when(memberships.lockActiveMember(tenant, member)).thenReturn(false);
        assertThrows(
                BusinessException.class,
                () -> service.requireCurrentJob(context, documentId, versionId, jobId));
        verifyNoInteractions(authorization);
        when(memberships.lockActiveMember(tenant, member)).thenReturn(true);
        doThrow(new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE))
                .when(authorization)
                .requireKbRole(tenant, member, kb, KbCapability.EDIT);
        assertThrows(
                BusinessException.class,
                () -> service.requireCurrentJob(context, documentId, versionId, jobId));
        verify(documents, never()).document(tenant, documentId, true);
        verify(documents, never()).version(tenant, documentId, versionId, true);
    }

    @Test
    void deletedDocumentStopsBeforeVersionLock() {
        for (String state : new String[] {"DELETING", "DELETED"}) {
            when(documents.document(tenant, documentId, true)).thenReturn(document(state));
            assertThrows(
                    BusinessException.class,
                    () -> service.requireCurrentJob(context, documentId, versionId, jobId));
        }
        verify(documents, never()).version(tenant, documentId, versionId, true);
    }

    private Document document(String state) {
        return new Document(documentId, kb, "Current job", state, null, 1, 2, Instant.EPOCH);
    }

    private Version version(String status, ResourceId currentJob) {
        return new Version(
                versionId,
                documentId,
                new ResourceId("8"),
                1,
                status,
                null,
                currentJob,
                "parser",
                "chunk",
                "a".repeat(64),
                null,
                null,
                null,
                Instant.EPOCH);
    }
}
