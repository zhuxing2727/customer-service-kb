package com.zhuxing.cskb.knowledge.application.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.PublishedEvidence;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData;
import com.zhuxing.cskb.knowledge.domain.repository.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class PublishedEvidenceServiceTest {
    private final ResourceId t = new ResourceId("1"), m = new ResourceId("2");

    private ResourceId id(String value) {
        return new ResourceId(value);
    }

    @Test
    void fullDependencyCheckFailsIfEvenAnUncitedPromptSourceDisappears() {
        var docs = mock(DocumentRepository.class);
        var builds = mock(IndexBuildRepository.class);
        when(docs.tenant(t, false))
                .thenReturn(new DocumentData.TenantState("g1", null, 1, 1, false));
        when(docs.activeMember(t, m)).thenReturn(true);
        var first =
                new PublishedEvidence.Candidate(
                        id("3"), id("4"), id("5"), id("6"), id("7"), id("8"));
        var second =
                new PublishedEvidence.Candidate(
                        id("3"), id("4"), id("5"), id("6"), id("7"), id("9"));
        var source =
                new DocumentData.EvidenceTuple(
                        first.kbId(),
                        first.documentId(),
                        first.versionId(),
                        first.manifestId(),
                        first.indexBuildId(),
                        first.chunkId());
        var chunk =
                new DocumentData.Chunk(
                        id("8"),
                        id("3"),
                        id("4"),
                        id("5"),
                        id("6"),
                        0,
                        "Allowed",
                        "a".repeat(64),
                        7,
                        0,
                        7,
                        null,
                        null,
                        null,
                        "PARAGRAPH",
                        "{}",
                        "NORMAL",
                        Instant.EPOCH);
        when(builds.authoritativeCandidates(eq(t), eq(m), eq("g1"), anyList()))
                .thenReturn(List.of(new DocumentData.Evidence(source, "Title", chunk)));
        assertFalse(
                new PublishedEvidenceApplicationService(docs, builds)
                        .revalidateAll(t, m, "g1", List.of(first, second)));
    }

    @Test
    void changedGenerationNeverConsultsCandidateBody() {
        var docs = mock(DocumentRepository.class);
        var builds = mock(IndexBuildRepository.class);
        when(docs.tenant(t, false))
                .thenReturn(new DocumentData.TenantState("g2", null, 2, 3, false));
        when(docs.activeMember(t, m)).thenReturn(true);
        var candidate =
                new PublishedEvidence.Candidate(
                        id("3"), id("4"), id("5"), id("6"), id("7"), id("8"));
        assertTrue(
                new PublishedEvidenceApplicationService(docs, builds)
                        .authorize(t, m, "g1", List.of(candidate))
                        .isEmpty());
        verifyNoInteractions(builds);
    }

    @Test
    void emptyDependenciesNeverProduceAnAuthorizationGrant() {
        var docs = mock(DocumentRepository.class);
        var builds = mock(IndexBuildRepository.class);
        assertFalse(
                new PublishedEvidenceApplicationService(docs, builds)
                        .revalidateAll(t, m, "g1", List.of()));
        verifyNoInteractions(docs, builds);
    }

    @Test
    void epochChangeBetweenCandidateBatchesInvalidatesTheEntireApprovedSet() {
        var docs = mock(DocumentRepository.class);
        var builds = mock(IndexBuildRepository.class);
        when(docs.tenant(t, false))
                .thenReturn(
                        new DocumentData.TenantState("g1", null, 1, 1, false),
                        new DocumentData.TenantState("g1", null, 2, 1, false));
        when(docs.activeMember(t, m)).thenReturn(true);
        var candidate =
                new PublishedEvidence.Candidate(
                        id("3"), id("4"), id("5"), id("6"), id("7"), id("8"));
        var source =
                new DocumentData.EvidenceTuple(
                        id("3"), id("4"), id("5"), id("6"), id("7"), id("8"));
        var chunk =
                new DocumentData.Chunk(
                        id("8"),
                        id("3"),
                        id("4"),
                        id("5"),
                        id("6"),
                        0,
                        "Allowed",
                        "a".repeat(64),
                        7,
                        0,
                        7,
                        null,
                        null,
                        null,
                        "PARAGRAPH",
                        "{}",
                        "NORMAL",
                        Instant.EPOCH);
        when(builds.authoritativeCandidates(eq(t), eq(m), eq("g1"), anyList()))
                .thenReturn(List.of(new DocumentData.Evidence(source, "Title", chunk)));
        assertTrue(
                new PublishedEvidenceApplicationService(docs, builds)
                        .authorize(t, m, "g1", List.of(candidate))
                        .isEmpty());
        verify(docs, times(2)).tenant(t, false);
    }
}
