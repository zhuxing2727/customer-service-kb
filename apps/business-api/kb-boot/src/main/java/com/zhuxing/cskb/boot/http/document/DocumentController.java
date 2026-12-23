package com.zhuxing.cskb.boot.http.document;

import com.zhuxing.cskb.boot.http.RequestMetadataProvider;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.boot.security.TenantAccess;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.DocumentOperations;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
public class DocumentController {
    public record ChangeRequest(String title, String state, Long rowVersion) {}

    public record PublishRequest(String versionId, Long expectedRowVersion) {}

    private final DocumentOperations documents;
    private final RequestMetadataProvider metadata;
    private final Clock clock;

    public DocumentController(
            DocumentOperations documents, RequestMetadataProvider metadata, Clock clock) {
        this.documents = documents;
        this.metadata = metadata;
        this.clock = clock;
    }

    private <T> ApiEnvelope<T> ok(T value) {
        return ApiEnvelope.success(value, metadata.requestId(), clock);
    }

    @GetMapping("/api/v1/knowledge-bases/{kbId}/documents")
    public ApiEnvelope<DocumentOperations.Page<DocumentOperations.Document>> list(
            @PathVariable String kbId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String cursor) {
        var tenant = TenantAccess.current();
        return ok(
                documents.list(
                        tenant.tenantId(),
                        tenant.memberId(),
                        new ResourceId(kbId),
                        status,
                        keyword,
                        cursor));
    }

    @GetMapping("/api/v1/documents/{documentId}")
    public ApiEnvelope<DocumentOperations.Document> detail(@PathVariable String documentId) {
        var tenant = TenantAccess.current();
        return ok(
                documents.detail(tenant.tenantId(), tenant.memberId(), new ResourceId(documentId)));
    }

    @PatchMapping("/api/v1/documents/{documentId}")
    public ApiEnvelope<DocumentOperations.Document> change(
            @PathVariable String documentId, @RequestBody ChangeRequest request) {
        if (request.rowVersion() == null) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var tenant = TenantAccess.current();
        return ok(
                documents.change(
                        tenant.tenantId(),
                        tenant.memberId(),
                        new ResourceId(documentId),
                        new DocumentOperations.Change(
                                request.title(), request.state(), request.rowVersion())));
    }

    @PostMapping("/api/v1/documents/{documentId}/publish")
    public ApiEnvelope<DocumentOperations.Published> publish(
            @PathVariable String documentId,
            @RequestBody PublishRequest request,
            @RequestHeader("Idempotency-Key") String key) {
        if (request.expectedRowVersion() == null)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var tenant = TenantAccess.current();
        return ok(
                documents.publish(
                        tenant.tenantId(),
                        tenant.memberId(),
                        new ResourceId(documentId),
                        new ResourceId(request.versionId()),
                        request.expectedRowVersion(),
                        key));
    }

    @GetMapping("/api/v1/documents/{documentId}/versions")
    public ApiEnvelope<DocumentOperations.Page<DocumentOperations.Version>> versions(
            @PathVariable String documentId, @RequestParam(required = false) String cursor) {
        var tenant = TenantAccess.current();
        return ok(
                documents.versions(
                        tenant.tenantId(), tenant.memberId(), new ResourceId(documentId), cursor));
    }

    @GetMapping("/api/v1/documents/{documentId}/versions/{versionId}")
    public ApiEnvelope<DocumentOperations.Version> version(
            @PathVariable String documentId, @PathVariable String versionId) {
        var tenant = TenantAccess.current();
        return ok(
                documents.version(
                        tenant.tenantId(),
                        tenant.memberId(),
                        new ResourceId(documentId),
                        new ResourceId(versionId)));
    }

    @GetMapping("/api/v1/documents/{documentId}/versions/{versionId}/chunks")
    public ApiEnvelope<DocumentOperations.Page<DocumentOperations.Chunk>> chunks(
            @PathVariable String documentId,
            @PathVariable String versionId,
            @RequestParam(required = false) String cursor) {
        var tenant = TenantAccess.current();
        return ok(
                documents.chunks(
                        tenant.tenantId(),
                        tenant.memberId(),
                        new ResourceId(documentId),
                        new ResourceId(versionId),
                        cursor));
    }

    @GetMapping("/api/v1/documents/{documentId}/versions/{versionId}/download")
    public ResponseEntity<StreamingResponseBody> download(
            @PathVariable String documentId, @PathVariable String versionId) {
        var tenant = TenantAccess.current();
        var download =
                documents.download(
                        tenant.tenantId(),
                        tenant.memberId(),
                        new ResourceId(documentId),
                        new ResourceId(versionId));
        StreamingResponseBody body =
                output -> {
                    try (var input = download.body()) {
                        input.transferTo(output);
                    }
                };
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentLength(download.size())
                .contentType(MediaType.parseMediaType(download.contentType()))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(download.filename(), StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .body(body);
    }
}
