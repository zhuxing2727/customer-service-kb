package com.zhuxing.cskb.knowledge.application.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.KnowledgeDeletion;
import com.zhuxing.cskb.knowledge.application.gateway.DocumentMutationGateway;
import com.zhuxing.cskb.knowledge.application.gateway.EvidenceAuthorization;
import com.zhuxing.cskb.knowledge.domain.model.KnowledgeDeletionData;
import com.zhuxing.cskb.knowledge.domain.repository.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class KnowledgeDeletionReplayTest {
    @Test
    void ledgerReplayLocksInOrderAndBlocksAlreadyDeletingResourceWithoutActor() {
        var tenant = new ResourceId("1");
        var kb = new ResourceId("3");
        var document = new ResourceId("4");
        var request = new ResourceId("9");
        var docs = mock(DocumentRepository.class);
        var repo = mock(KnowledgeDeletionRepository.class);
        var auth = mock(EvidenceAuthorization.class);
        var mutations = mock(DocumentMutationGateway.class);
        var domainScope = KnowledgeDeletionData.Scope.DOCUMENT;
        var control = new KnowledgeDeletionData.Control(kb, "DELETING", 99, "9");
        when(repo.control(tenant, domainScope, document, false)).thenReturn(control);
        when(repo.control(tenant, domainScope, document, true)).thenReturn(control);
        when(repo.snapshot(tenant, domainScope, document))
                .thenReturn(
                        new KnowledgeDeletionData.Snapshot(
                                kb, List.of(document), List.of(), List.of(), List.of(), List.of()));
        var service = new KnowledgeDeletionApplicationService(docs, repo, auth, mutations);
        var result =
                service.replayBlock(tenant, KnowledgeDeletion.Scope.DOCUMENT, document, request);
        assertEquals(List.of(document), result.documentIds());
        var order = inOrder(docs, repo, mutations);
        order.verify(docs).lockTenantForDeletion(tenant);
        order.verify(repo).control(tenant, domainScope, document, false);
        order.verify(repo).lockKnowledgeBase(tenant, kb);
        order.verify(repo).control(tenant, domainScope, document, true);
        order.verify(repo).block(tenant, domainScope, document, request);
        order.verify(docs).bumpEpochs(tenant);
        order.verify(mutations).changed(tenant, null, document, "DOCUMENT_DELETION_REPLAYED");
        verifyNoInteractions(auth);
    }
}
