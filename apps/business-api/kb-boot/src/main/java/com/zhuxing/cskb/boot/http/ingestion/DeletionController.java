package com.zhuxing.cskb.boot.http.ingestion;

import com.zhuxing.cskb.boot.http.RequestMetadataProvider;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.DeletionCoordinator;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(
        name = {"CSKB_BACKEND_ENABLED", "CSKB_AUTH_ENABLED"},
        havingValue = "true")
public class DeletionController {
    public record DeleteRequest(long expectedRowVersion) {}

    public record DeleteKnowledgeBase(String confirmName) {}

    public record Accepted(ResourceId deleteRequestId, String status, String statusUrl) {}

    private final DeletionCoordinator deletion;
    private final RequestMetadataProvider metadata;
    private final Clock clock;

    public DeletionController(
            DeletionCoordinator deletion, RequestMetadataProvider metadata, Clock clock) {
        this.deletion = deletion;
        this.metadata = metadata;
        this.clock = clock;
    }

    private <T> ApiEnvelope<T> ok(T data) {
        return ApiEnvelope.success(data, metadata.requestId(), clock);
    }

    @DeleteMapping("/api/v1/documents/{documentId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiEnvelope<Accepted> document(
            @PathVariable String documentId,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody DeleteRequest request) {
        if (request.expectedRowVersion() < 0)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var status =
                deletion.request(
                        IngestionHttpSupport.context(),
                        key,
                        new DeletionCoordinator.Delete(
                                "DOCUMENT",
                                new ResourceId(documentId),
                                "USER_REQUEST",
                                request.expectedRowVersion(),
                                null));
        return ok(accepted(status));
    }

    @DeleteMapping("/api/v1/knowledge-bases/{kbId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiEnvelope<Accepted> knowledgeBase(
            @PathVariable String kbId,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody DeleteKnowledgeBase request) {
        if (request.confirmName() == null
                || request.confirmName().isBlank()
                || request.confirmName().length() > 128)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var status =
                deletion.request(
                        IngestionHttpSupport.context(),
                        key,
                        new DeletionCoordinator.Delete(
                                "KB",
                                new ResourceId(kbId),
                                "USER_REQUEST",
                                0,
                                request.confirmName()));
        return ok(accepted(status));
    }

    @GetMapping("/api/v1/deletion-requests/{deleteRequestId}")
    public ApiEnvelope<DeletionCoordinator.Status> status(@PathVariable String deleteRequestId) {
        return ok(deletion.status(IngestionHttpSupport.context(), new ResourceId(deleteRequestId)));
    }

    private Accepted accepted(DeletionCoordinator.Status s) {
        return new Accepted(
                s.deleteRequestId(),
                s.status(),
                "/api/v1/deletion-requests/" + s.deleteRequestId().value());
    }
}
