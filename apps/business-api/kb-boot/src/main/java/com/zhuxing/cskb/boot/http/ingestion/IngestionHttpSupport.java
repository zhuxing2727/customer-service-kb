package com.zhuxing.cskb.boot.http.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.api.IngestionWorkerControl;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** HTTP boundary context and JSON assembly; controllers only invoke the module API. */
@Component
public final class IngestionHttpSupport {
    private final ObjectMapper json;

    public IngestionHttpSupport(ObjectMapper json) {
        this.json = json;
    }

    public static ExecutionContext context() {
        return ExecutionContexts.current();
    }

    public record ClaimDto(
            ResourceId jobId,
            String disposition,
            String messageDisposition,
            int attempt,
            long fencingToken,
            Instant leaseExpiresAt,
            boolean cancelRequested,
            String terminalStatus,
            JsonNode work) {}

    public ClaimDto claim(IngestionWorkerControl.ClaimResult result) {
        try {
            JsonNode work = result.workJson() == null ? null : json.readTree(result.workJson());
            return new ClaimDto(
                    result.jobId(),
                    result.disposition(),
                    result.messageDisposition(),
                    result.attempt(),
                    result.fencingToken(),
                    result.leaseExpiresAt(),
                    result.cancelRequested(),
                    result.terminalStatus(),
                    work);
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("INVALID_WORK_ASSIGNMENT", failure);
        }
    }
}
