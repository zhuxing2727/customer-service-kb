package com.zhuxing.cskb.conversation.infrastructure.integration;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.*;
import com.zhuxing.cskb.conversation.application.gateway.*;
import com.zhuxing.cskb.identity.api.TenantAdministration;
import com.zhuxing.cskb.knowledge.api.*;
import java.util.*;

public final class KnowledgeConversationEvidence implements ConversationKnowledgeGateway {
    private final PublishedEvidence evidence;
    private final DocumentOperations documents;
    private final KnowledgeBaseFacade knowledgeBases;
    private final TenantAdministration members;
    private final GovernanceConversationExecution models;

    public KnowledgeConversationEvidence(
            PublishedEvidence evidence,
            DocumentOperations documents,
            KnowledgeBaseFacade knowledgeBases,
            TenantAdministration members,
            GovernanceConversationExecution models) {
        this.evidence = evidence;
        this.documents = documents;
        this.knowledgeBases = knowledgeBases;
        this.members = members;
        this.models = models;
    }

    @Override
    public void verifyMember(ExecutionContext c) {
        members.currentTenant(c.tenant().tenantId(), c.tenant().memberId());
    }

    @Override
    public Snapshot snapshot(ExecutionContext c, List<ResourceId> kbIds) {
        verifyMember(c);
        for (var kb : kbIds) knowledgeBases.get(c.tenant().tenantId(), c.tenant().memberId(), kb);
        var s = evidence.snapshot(c.tenant().tenantId(), c.tenant().memberId());
        boolean published =
                kbIds.stream()
                        .anyMatch(
                                kb ->
                                        documents
                                                .list(
                                                        c.tenant().tenantId(),
                                                        c.tenant().memberId(),
                                                        kb,
                                                        "PUBLISHED",
                                                        null,
                                                        null)
                                                .items()
                                                .stream()
                                                .anyMatch(d -> d.publishedVersionId() != null));
        String signature = models.selected(c, "QUERY_EMBEDDING").configSignature();
        return new Snapshot(s.authzEpoch(), s.generation(), signature, published);
    }

    @Override
    public List<ConversationSource> approve(
            ExecutionContext c,
            List<ResourceId> kbIds,
            String generation,
            List<RetrievalGateway.Candidate> candidates) {
        var byVersion = new HashMap<ResourceId, DocumentOperations.Document>();
        var wanted =
                candidates.stream()
                        .map(RetrievalGateway.Candidate::versionId)
                        .collect(java.util.stream.Collectors.toSet());
        for (var kb : kbIds) {
            String cursor = null;
            do {
                var page =
                        documents.list(
                                c.tenant().tenantId(),
                                c.tenant().memberId(),
                                kb,
                                "PUBLISHED",
                                null,
                                cursor);
                for (var doc : page.items())
                    if (wanted.contains(doc.publishedVersionId()))
                        byVersion.put(doc.publishedVersionId(), doc);
                cursor = page.nextCursor();
            } while (cursor != null && byVersion.size() < wanted.size());
        }
        var tuples = new ArrayList<PublishedEvidence.Candidate>();
        for (var candidate : candidates) {
            var doc = byVersion.get(candidate.versionId());
            if (doc != null)
                tuples.add(
                        new PublishedEvidence.Candidate(
                                doc.kbId(),
                                doc.documentId(),
                                candidate.versionId(),
                                candidate.manifestId(),
                                candidate.indexBuildId(),
                                candidate.chunkId()));
        }
        long epoch = evidence.snapshot(c.tenant().tenantId(), c.tenant().memberId()).authzEpoch();
        return evidence
                .authorize(c.tenant().tenantId(), c.tenant().memberId(), generation, tuples)
                .stream()
                .map(e -> source(e, generation, epoch))
                .toList();
    }

    private static PublishedEvidence.Candidate tuple(ConversationSource s) {
        return new PublishedEvidence.Candidate(
                s.kbId(),
                s.documentId(),
                s.versionId(),
                s.manifestId(),
                s.indexBuildId(),
                s.chunkId());
    }

    private static ConversationSource source(
            PublishedEvidence.Evidence e, String generation, long epoch) {
        var s = e.source();
        var l = e.location();
        return new ConversationSource(
                s.kbId(),
                s.documentId(),
                s.versionId(),
                s.manifestId(),
                s.chunkId(),
                s.indexBuildId(),
                generation,
                e.contentSha256(),
                epoch,
                e.content(),
                e.title(),
                new ConversationApi.Location(
                        l.pageStart(), l.pageEnd(), l.headingPath(), l.charStart(), l.charEnd()),
                e.tokenCount());
    }

    private List<PublishedEvidence.Evidence> approved(
            ExecutionContext c, List<ConversationSource> sources, boolean historical) {
        var tuples = sources.stream().map(KnowledgeConversationEvidence::tuple).distinct().toList();
        if (historical)
            return evidence.authorizeHistorical(
                    c.tenant().tenantId(), c.tenant().memberId(), tuples);
        var result = new ArrayList<PublishedEvidence.Evidence>();
        for (var group :
                sources.stream()
                        .collect(
                                java.util.stream.Collectors.groupingBy(
                                        ConversationSource::generation))
                        .entrySet())
            result.addAll(
                    evidence.authorize(
                            c.tenant().tenantId(),
                            c.tenant().memberId(),
                            group.getKey(),
                            group.getValue().stream()
                                    .map(KnowledgeConversationEvidence::tuple)
                                    .toList()));
        return result;
    }

    @Override
    public boolean recheck(
            ExecutionContext c, List<ConversationSource> sources, boolean historical) {
        if (sources.isEmpty()) return true;
        var actual = approved(c, sources, historical);
        return sources.stream()
                .allMatch(
                        expected ->
                                actual.stream()
                                        .anyMatch(
                                                e ->
                                                        tuple(expected).equals(e.source())
                                                                && expected.contentHash()
                                                                        .equals(
                                                                                e
                                                                                        .contentSha256())));
    }

    @Override
    public ConversationSource read(
            ExecutionContext c, ConversationSource source, boolean historical) {
        return approved(c, List.of(source), historical).stream()
                .filter(
                        e ->
                                tuple(source).equals(e.source())
                                        && source.contentHash().equals(e.contentSha256()))
                .findFirst()
                .map(e -> source(e, source.generation(), source.authzEpoch()))
                .orElse(null);
    }
}
