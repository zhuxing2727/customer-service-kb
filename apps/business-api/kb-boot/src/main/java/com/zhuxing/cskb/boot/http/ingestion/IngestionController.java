package com.zhuxing.cskb.boot.http.ingestion;

import com.zhuxing.cskb.boot.http.RequestMetadataProvider;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.IngestionFacade;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(
        name = {"CSKB_BACKEND_ENABLED", "CSKB_AUTH_ENABLED"},
        havingValue = "true")
public class IngestionController {
    public record UploadRequest(String kbId, String fileName, long size, String mime) {}

    public record CompleteRequest(String title, String documentId) {}

    public record RetryRequest(long expectedRowVersion) {}

    private final IngestionFacade ingestion;
    private final RequestMetadataProvider metadata;
    private final Clock clock;

    public IngestionController(
            IngestionFacade ingestion, RequestMetadataProvider metadata, Clock clock) {
        this.ingestion = ingestion;
        this.metadata = metadata;
        this.clock = clock;
    }

    private ExecutionContext context() {
        return IngestionHttpSupport.context();
    }

    private <T> ApiEnvelope<T> ok(T data) {
        return ApiEnvelope.success(data, metadata.requestId(), clock);
    }

    @PostMapping("/api/v1/uploads")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiEnvelope<IngestionFacade.Upload> upload(
            @RequestHeader("Idempotency-Key") String key, @RequestBody UploadRequest request) {
        return ok(
                ingestion.createUpload(
                        context(),
                        key,
                        new IngestionFacade.CreateUpload(
                                new ResourceId(request.kbId()),
                                request.fileName(),
                                request.size(),
                                request.mime())));
    }

    @PostMapping("/api/v1/uploads/{fileObjectId}/complete")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiEnvelope<IngestionFacade.Accepted> complete(
            @PathVariable String fileObjectId,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody CompleteRequest request) {
        return ok(
                ingestion.completeUpload(
                        context(),
                        new ResourceId(fileObjectId),
                        key,
                        new IngestionFacade.CompleteUpload(
                                request.title(),
                                request.documentId() == null
                                        ? null
                                        : new ResourceId(request.documentId()))));
    }

    @GetMapping("/api/v1/jobs/{jobId}")
    public ApiEnvelope<IngestionFacade.Job> job(@PathVariable String jobId) {
        return ok(ingestion.job(context(), new ResourceId(jobId)));
    }

    @PostMapping("/api/v1/jobs/{jobId}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiEnvelope<IngestionFacade.JobAccepted> retry(
            @PathVariable String jobId,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody RetryRequest request) {
        return ok(
                ingestion.retry(
                        context(), new ResourceId(jobId), key, request.expectedRowVersion()));
    }

    @PostMapping("/api/v1/jobs/{jobId}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiEnvelope<IngestionFacade.JobAccepted> cancel(@PathVariable String jobId) {
        return ok(ingestion.cancel(context(), new ResourceId(jobId)));
    }
}
