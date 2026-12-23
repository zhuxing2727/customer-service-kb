package com.zhuxing.cskb.knowledge.application.service;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.pagination.CursorPosition;
import com.zhuxing.cskb.common.validation.InputLimits;
import com.zhuxing.cskb.knowledge.api.DocumentOperations;
import com.zhuxing.cskb.knowledge.api.KbAccess;
import com.zhuxing.cskb.knowledge.api.KbCapability;
import com.zhuxing.cskb.knowledge.application.gateway.DocumentCursorGateway;
import com.zhuxing.cskb.knowledge.application.gateway.DocumentFileGateway;
import com.zhuxing.cskb.knowledge.application.gateway.DocumentMutationGateway;
import com.zhuxing.cskb.knowledge.application.gateway.EvidenceAuthorization;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData;
import com.zhuxing.cskb.knowledge.domain.policy.PublishPolicy;
import com.zhuxing.cskb.knowledge.domain.repository.DocumentRepository;
import com.zhuxing.cskb.knowledge.domain.repository.IndexBuildRepository;
import com.zhuxing.cskb.knowledge.domain.repository.ManifestRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.transaction.annotation.Transactional;

public class DocumentApplicationService implements DocumentOperations {
    private static final int PAGE_SIZE = 20;
    private final DocumentRepository documents;
    private final ManifestRepository manifests;
    private final IndexBuildRepository builds;
    private final EvidenceAuthorization authorization;
    private final DocumentFileGateway files;
    private final DocumentMutationGateway mutations;
    private final DocumentCursorGateway cursors;
    private final PublishPolicy publishPolicy;
    private final IdGenerator ids;
    private final Clock clock;

    public DocumentApplicationService(
            DocumentRepository documents,
            ManifestRepository manifests,
            IndexBuildRepository builds,
            EvidenceAuthorization authorization,
            DocumentFileGateway files,
            DocumentMutationGateway mutations,
            DocumentCursorGateway cursors,
            PublishPolicy publishPolicy,
            IdGenerator ids,
            Clock clock) {
        this.documents = documents;
        this.manifests = manifests;
        this.builds = builds;
        this.authorization = authorization;
        this.files = files;
        this.mutations = mutations;
        this.cursors = cursors;
        this.publishPolicy = publishPolicy;
        this.ids = ids;
        this.clock = clock;
    }

    @Override
    @Transactional
    public UploadedVersion registerUploadedVersion(RegisterUpload command) {
        require(
                command != null
                        && command.tenantId() != null
                        && command.memberId() != null
                        && command.kbId() != null
                        && command.fileObjectId() != null,
                ErrorCode.VALIDATION_ERROR);
        require(
                (command.documentId() == null) != (command.title() == null),
                ErrorCode.VALIDATION_ERROR);
        require(
                command.sourceSha256() != null && command.sourceSha256().matches("[a-f0-9]{64}"),
                ErrorCode.VALIDATION_ERROR);
        String parser = profile(command.parserProfile());
        String chunker = profile(command.chunkProfile());
        var tenant = documents.tenant(command.tenantId(), true);
        require(!tenant.frozen(), ErrorCode.MIGRATION_FROZEN);
        documents.lockKnowledgeBase(command.tenantId(), command.kbId());
        authorization.requireKbRole(
                command.tenantId(), command.memberId(), command.kbId(), KbCapability.EDIT);
        files.requireVerified(
                command.tenantId(), command.kbId(), command.fileObjectId(), command.sourceSha256());
        var previous =
                documents.versionForFile(
                        command.tenantId(), command.kbId(), command.fileObjectId());
        if (previous != null) {
            require(
                    command.documentId() == null
                            || command.documentId().equals(previous.documentId()),
                    ErrorCode.IDEMPOTENCY_CONFLICT);
            var existing = owned(command.tenantId(), previous.documentId(), false);
            require(existing.kbId().equals(command.kbId()), ErrorCode.RESOURCE_UNAVAILABLE);
            require(
                    command.title() == null || title(command.title()).equals(existing.title()),
                    ErrorCode.IDEMPOTENCY_CONFLICT);
            require(
                    Objects.equals(previous.sourceSha256(), command.sourceSha256())
                            && parser.equals(previous.parserProfile())
                            && chunker.equals(previous.chunkProfile()),
                    ErrorCode.IDEMPOTENCY_CONFLICT);
            return new UploadedVersion(previous.documentId(), previous.id(), previous.versionNo());
        }
        DocumentData.Document document;
        if (command.documentId() == null) {
            document =
                    new DocumentData.Document(
                            ids.next(),
                            command.kbId(),
                            title(command.title()),
                            "DRAFT",
                            null,
                            1,
                            1,
                            clock.instant());
            documents.insertDocument(command.tenantId(), command.memberId(), document);
        } else {
            document = owned(command.tenantId(), command.documentId(), true);
            require(document.kbId().equals(command.kbId()), ErrorCode.RESOURCE_UNAVAILABLE);
            require(!document.state().equals("ARCHIVED"), ErrorCode.VERSION_CONFLICT);
        }
        var version =
                new DocumentData.Version(
                        ids.next(),
                        document.id(),
                        command.fileObjectId(),
                        document.nextVersionNo(),
                        "STORED",
                        null,
                        null,
                        parser,
                        chunker,
                        command.sourceSha256(),
                        null,
                        null,
                        null,
                        clock.instant());
        documents.insertVersion(command.tenantId(), command.memberId(), version);
        documents.advanceVersion(command.tenantId(), document, command.memberId());
        return new UploadedVersion(document.id(), version.id(), version.versionNo());
    }

    @Override
    public Page<Document> list(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId kbId,
            String status,
            String keyword,
            String cursor) {
        documents.tenant(tenantId, false);
        var access = authorization.requireKbRole(tenantId, memberId, kbId, KbCapability.READ);
        String filter = stateFilter(status);
        String search = InputLimits.text(keyword, 100, false);
        boolean drafts = access != KbAccess.VIEWER;
        String query = "documents|" + kbId.value() + "|" + drafts + "|" + filter + "|" + search;
        var window =
                window(
                        tenantId,
                        memberId,
                        query,
                        cursor,
                        documents.documentUpper(tenantId, kbId, drafts, filter, search));
        if (window == null) return new Page<>(List.of(), null);
        var rows = documents.documents(tenantId, kbId, drafts, filter, search, page(window));
        return output(
                tenantId,
                memberId,
                query,
                window,
                rows,
                row -> new CursorPosition(row.createdAt(), row.id()),
                DocumentApplicationService::dto);
    }

    @Override
    public Document detail(ResourceId tenantId, ResourceId memberId, ResourceId documentId) {
        var document = visible(tenantId, memberId, documentId);
        return dto(document);
    }

    @Override
    public Page<Version> versions(
            ResourceId tenantId, ResourceId memberId, ResourceId documentId, String cursor) {
        var document = visible(tenantId, memberId, documentId);
        var role =
                authorization.requireKbRole(tenantId, memberId, document.kbId(), KbCapability.READ);
        ResourceId only = role == KbAccess.VIEWER ? document.publishedVersionId() : null;
        String query = "versions|" + documentId.value() + "|" + only;
        var window =
                window(
                        tenantId,
                        memberId,
                        query,
                        cursor,
                        documents.versionUpper(tenantId, documentId, only));
        if (window == null) return new Page<>(List.of(), null);
        return output(
                tenantId,
                memberId,
                query,
                window,
                documents.versions(tenantId, documentId, only, page(window)),
                row -> new CursorPosition(row.createdAt(), row.id()),
                DocumentApplicationService::dto);
    }

    @Override
    public Version version(
            ResourceId tenantId, ResourceId memberId, ResourceId documentId, ResourceId versionId) {
        return dto(visibleVersion(tenantId, memberId, documentId, versionId));
    }

    @Override
    public Page<Chunk> chunks(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId documentId,
            ResourceId versionId,
            String cursor) {
        var version = visibleVersion(tenantId, memberId, documentId, versionId);
        if (version.activeManifestId() == null) return new Page<>(List.of(), null);
        var manifest = manifests.find(tenantId, version.activeManifestId(), false);
        require(
                manifest != null
                        && manifest.status().equals("ACTIVE")
                        && manifest.importedChunkCount() == manifest.chunkCount(),
                ErrorCode.RESOURCE_UNAVAILABLE);
        String query =
                "chunks|"
                        + documentId.value()
                        + "|"
                        + versionId.value()
                        + "|"
                        + version.activeManifestId().value();
        var window =
                window(
                        tenantId,
                        memberId,
                        query,
                        cursor,
                        documents.chunkUpper(tenantId, version.activeManifestId()));
        if (window == null) return new Page<>(List.of(), null);
        return output(
                tenantId,
                memberId,
                query,
                window,
                documents.chunks(tenantId, version.activeManifestId(), page(window)),
                row -> new CursorPosition(row.createdAt(), row.id()),
                DocumentApplicationService::dto);
    }

    @Override
    public Download download(
            ResourceId tenantId, ResourceId memberId, ResourceId documentId, ResourceId versionId) {
        var document = visible(tenantId, memberId, documentId);
        var version = visibleVersion(tenantId, memberId, documentId, versionId);
        return files.open(tenantId, document.kbId(), version.fileObjectId());
    }

    @Override
    @Transactional
    public Document change(
            ResourceId tenantId, ResourceId memberId, ResourceId documentId, Change command) {
        require(
                command != null
                        && command.rowVersion() >= 1
                        && (command.title() != null || command.state() != null),
                ErrorCode.VALIDATION_ERROR);
        var tenant = documents.tenant(tenantId, true);
        require(!tenant.frozen(), ErrorCode.MIGRATION_FROZEN);
        var first = owned(tenantId, documentId, false);
        documents.lockKnowledgeBase(tenantId, first.kbId());
        var document = owned(tenantId, documentId, true);
        authorization.requireKbRole(tenantId, memberId, document.kbId(), KbCapability.EDIT);
        require(document.rowVersion() == command.rowVersion(), ErrorCode.VERSION_CONFLICT);
        String state = command.state() == null ? document.state() : command.state();
        require(
                state.equals("ACTIVE")
                        || state.equals("ARCHIVED")
                        || (command.state() == null && state.equals("DRAFT")),
                ErrorCode.VALIDATION_ERROR);
        if (state.equals("ACTIVE")) requireUsablePublished(tenantId, document, tenant);
        documents.change(
                tenantId,
                memberId,
                document,
                command.title() == null ? document.title() : title(command.title()),
                state);
        documents.bumpEpochs(tenantId);
        mutations.changed(
                tenantId,
                memberId,
                documentId,
                state.equals("ARCHIVED") ? "DOCUMENT_ARCHIVED" : "DOCUMENT_UPDATED");
        return dto(owned(tenantId, documentId, false));
    }

    @Override
    public Published publish(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId documentId,
            ResourceId versionId,
            long expectedRowVersion,
            String idempotencyKey) {
        require(
                versionId != null
                        && expectedRowVersion >= 0
                        && idempotencyKey != null
                        && idempotencyKey.matches("[A-Za-z0-9._:-]{8,128}"),
                ErrorCode.VALIDATION_ERROR);
        ResourceId saved =
                mutations.publication(
                        tenantId,
                        memberId,
                        documentId,
                        versionId,
                        expectedRowVersion,
                        idempotencyKey,
                        () ->
                                publishLocked(
                                        tenantId,
                                        memberId,
                                        documentId,
                                        versionId,
                                        expectedRowVersion));
        var document = visible(tenantId, memberId, documentId);
        authorization.requireKbRole(tenantId, memberId, document.kbId(), KbCapability.EDIT);
        require(
                documents.version(tenantId, documentId, saved, false) != null,
                ErrorCode.RESOURCE_UNAVAILABLE);
        return new Published(documentId, saved, document.rowVersion());
    }

    private ResourceId publishLocked(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId documentId,
            ResourceId versionId,
            long expected) {
        var tenant = documents.tenant(tenantId, true);
        var first = owned(tenantId, documentId, false);
        documents.lockKnowledgeBase(tenantId, first.kbId());
        var document = owned(tenantId, documentId, true);
        authorization.requireKbRole(tenantId, memberId, document.kbId(), KbCapability.EDIT);
        var version = documents.version(tenantId, documentId, versionId, true);
        require(version != null, ErrorCode.RESOURCE_UNAVAILABLE);
        var manifest =
                version.activeManifestId() == null
                        ? null
                        : manifests.find(tenantId, version.activeManifestId(), true);
        boolean currentReady =
                manifest != null && builds.active(tenantId, manifest.id(), tenant.generation());
        boolean targetReady =
                tenant.targetGeneration() == null
                        || (manifest != null
                                && builds.active(
                                        tenantId, manifest.id(), tenant.targetGeneration()));
        boolean degraded = manifest != null && documents.hasDegradedChunks(tenantId, manifest.id());
        publishPolicy.requirePublishable(
                document, version, manifest, tenant, currentReady, targetReady, degraded, expected);
        documents.publish(tenantId, memberId, document, versionId);
        documents.bumpEpochs(tenantId);
        mutations.changed(tenantId, memberId, documentId, "DOCUMENT_PUBLISHED");
        return versionId;
    }

    @Override
    @Transactional
    public void attachCurrentJob(
            ResourceId tenantId, ResourceId documentId, ResourceId versionId, ResourceId jobId) {
        documents.tenant(tenantId, true);
        var first = owned(tenantId, documentId, false);
        documents.lockKnowledgeBase(tenantId, first.kbId());
        owned(tenantId, documentId, true);
        require(
                documents.version(tenantId, documentId, versionId, true) != null && jobId != null,
                ErrorCode.RESOURCE_UNAVAILABLE);
        documents.attachCurrentJob(tenantId, documentId, versionId, jobId);
    }

    private DocumentData.Document visible(
            ResourceId tenantId, ResourceId memberId, ResourceId documentId) {
        documents.tenant(tenantId, false);
        var document = owned(tenantId, documentId, false);
        var role =
                authorization.requireKbRole(tenantId, memberId, document.kbId(), KbCapability.READ);
        require(
                role != KbAccess.VIEWER
                        || (document.state().equals("ACTIVE")
                                && document.publishedVersionId() != null),
                ErrorCode.RESOURCE_UNAVAILABLE);
        return document;
    }

    private DocumentData.Version visibleVersion(
            ResourceId tenantId, ResourceId memberId, ResourceId documentId, ResourceId versionId) {
        var document = visible(tenantId, memberId, documentId);
        var role =
                authorization.requireKbRole(tenantId, memberId, document.kbId(), KbCapability.READ);
        require(
                role != KbAccess.VIEWER || versionId.equals(document.publishedVersionId()),
                ErrorCode.RESOURCE_UNAVAILABLE);
        var version = documents.version(tenantId, documentId, versionId, false);
        require(version != null, ErrorCode.RESOURCE_UNAVAILABLE);
        return version;
    }

    private DocumentData.Document owned(ResourceId tenantId, ResourceId documentId, boolean lock) {
        var document = documents.document(tenantId, documentId, lock);
        require(
                document != null && !List.of("DELETING", "DELETED").contains(document.state()),
                ErrorCode.RESOURCE_UNAVAILABLE);
        return document;
    }

    private void requireUsablePublished(
            ResourceId tenantId, DocumentData.Document document, DocumentData.TenantState tenant) {
        require(document.publishedVersionId() != null, ErrorCode.VERSION_CONFLICT);
        var version =
                documents.version(tenantId, document.id(), document.publishedVersionId(), true);
        require(version != null && version.activeManifestId() != null, ErrorCode.VERSION_CONFLICT);
        var manifest = manifests.find(tenantId, version.activeManifestId(), true);
        require(
                manifest != null
                        && manifest.status().equals("ACTIVE")
                        && manifest.importedChunkCount() == manifest.chunkCount()
                        && builds.active(tenantId, manifest.id(), tenant.generation())
                        && (tenant.targetGeneration() == null
                                || builds.active(
                                        tenantId, manifest.id(), tenant.targetGeneration())),
                ErrorCode.VERSION_CONFLICT);
    }

    private DocumentCursorGateway.Window window(
            ResourceId tenantId,
            ResourceId memberId,
            String query,
            String token,
            DocumentData.CursorRow upper) {
        return cursors.open(
                tenantId,
                memberId,
                query,
                token,
                upper == null ? null : new CursorPosition(upper.createdAt(), upper.id()));
    }

    private DocumentData.PageRequest page(DocumentCursorGateway.Window window) {
        return new DocumentData.PageRequest(
                window.after() == null ? null : window.after().createdAt(),
                window.after() == null ? null : window.after().id().value(),
                window.upper().createdAt(),
                window.upper().id().value(),
                PAGE_SIZE + 1);
    }

    private <T, R> Page<R> output(
            ResourceId tenantId,
            ResourceId memberId,
            String query,
            DocumentCursorGateway.Window window,
            List<T> rows,
            Function<T, CursorPosition> position,
            Function<T, R> convert) {
        var selected = rows.stream().limit(PAGE_SIZE).toList();
        String next =
                rows.size() > PAGE_SIZE
                        ? cursors.next(
                                tenantId,
                                memberId,
                                query,
                                position.apply(selected.getLast()),
                                window.upper())
                        : null;
        return new Page<>(selected.stream().map(convert).toList(), next);
    }

    private static String stateFilter(String status) {
        if (status == null) return null;
        require(
                List.of("DRAFT", "PUBLISHED", "ARCHIVED").contains(status),
                ErrorCode.VALIDATION_ERROR);
        return status.equals("PUBLISHED") ? "ACTIVE" : status;
    }

    private static String title(String value) {
        String result = InputLimits.text(value, 255, true).strip();
        require(!result.isBlank(), ErrorCode.VALIDATION_ERROR);
        return result;
    }

    private static String profile(String value) {
        String result = InputLimits.text(value, 128, true);
        require(!result.isBlank(), ErrorCode.VALIDATION_ERROR);
        return result;
    }

    static Document dto(DocumentData.Document document) {
        return new Document(
                document.id(),
                document.kbId(),
                document.title(),
                document.state().equals("ACTIVE") ? "PUBLISHED" : document.state(),
                document.publishedVersionId(),
                document.rowVersion());
    }

    static Version dto(DocumentData.Version version) {
        String status =
                switch (version.processingStatus()) {
                    case "STORED", "QUEUED" -> "PENDING";
                    default -> version.processingStatus();
                };
        return new Version(
                version.id(),
                version.documentId(),
                version.versionNo(),
                status,
                version.activeManifestId(),
                version.pageCount(),
                version.chunkCount(),
                version.failureCode());
    }

    static Chunk dto(DocumentData.Chunk chunk) {
        return new Chunk(
                chunk.id(),
                chunk.chunkOrdinal(),
                chunk.content(),
                chunk.contentSha256(),
                new Location(
                        chunk.pageStart(),
                        chunk.pageEnd(),
                        chunk.headingPath(),
                        chunk.charStart(),
                        chunk.charEnd()));
    }

    private static void require(boolean value, ErrorCode code) {
        if (!value) throw new BusinessException(code);
    }
}
