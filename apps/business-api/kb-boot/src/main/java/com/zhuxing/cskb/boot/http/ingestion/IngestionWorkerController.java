package com.zhuxing.cskb.boot.http.ingestion;

import com.zhuxing.cskb.boot.http.RequestMetadataProvider;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.boot.http.ingestion.IngestionHttpSupport.ClaimDto;
import com.zhuxing.cskb.boot.security.ServiceAccess;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.IngestionWorkerControl;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(
        name = {"CSKB_BACKEND_ENABLED", "CSKB_INTERNAL_ENABLED"},
        havingValue = "true")
public class IngestionWorkerController {
    private final IngestionWorkerControl workers;
    private final IngestionHttpSupport http;
    private final RequestMetadataProvider metadata;
    private final Clock clock;

    public IngestionWorkerController(
            IngestionWorkerControl workers,
            IngestionHttpSupport http,
            RequestMetadataProvider metadata,
            Clock clock) {
        this.workers = workers;
        this.http = http;
        this.metadata = metadata;
        this.clock = clock;
    }

    private <T> ApiEnvelope<T> ok(T value) {
        return ApiEnvelope.success(value, metadata.requestId(), clock);
    }

    @PostMapping("/internal/v1/ingest-jobs/{jobId}/claim")
    public ApiEnvelope<ClaimDto> claim(
            @PathVariable String jobId, @RequestBody IngestionWorkerControl.Claim request) {
        ServiceAccess.requireResource("jobId", jobId);
        var result = workers.claim(IngestionHttpSupport.context(), new ResourceId(jobId), request);
        return ok(http.claim(result));
    }

    @PostMapping("/internal/v1/ingest-jobs/{jobId}/heartbeat")
    public ApiEnvelope<IngestionWorkerControl.HeartbeatResult> heartbeat(
            @PathVariable String jobId, @RequestBody IngestionWorkerControl.Heartbeat request) {
        ServiceAccess.requireResource("jobId", jobId);
        return ok(
                workers.heartbeat(IngestionHttpSupport.context(), new ResourceId(jobId), request));
    }

    @PostMapping("/internal/v1/ingest-jobs/{jobId}/chunk-id-allocation")
    public ApiEnvelope<IngestionWorkerControl.ChunkAllocation> allocate(
            @PathVariable String jobId, @RequestBody IngestionWorkerControl.Allocate request) {
        ServiceAccess.requireResource("jobId", jobId);
        return ok(workers.allocate(IngestionHttpSupport.context(), new ResourceId(jobId), request));
    }
}
