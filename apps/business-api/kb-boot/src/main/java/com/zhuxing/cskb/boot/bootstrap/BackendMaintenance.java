package com.zhuxing.cskb.boot.bootstrap;

import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.ConversationApi;
import com.zhuxing.cskb.governance.api.ModelCallService;
import com.zhuxing.cskb.ingestion.api.*;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.messaging.OutboxRelay;
import com.zhuxing.cskb.platform.infrastructure.persistence.TenantWorkDirectory;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Bounded, tenant-scoped repair loop. Every operation is fenced and safe across replicas. */
@Component
@ConditionalOnProperty(name = "CSKB_BACKEND_ENABLED", havingValue = "true")
public final class BackendMaintenance {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("cskb.maintenance");
    private final TenantWorkDirectory tenants;
    private final OutboxRelay relay;
    private final IngestionWorkerControl workers;
    private final IngestionResultHandler results;
    private final ModelCallService calls;
    private final ConversationApi conversations;
    private final DeletionCoordinator deletion;
    private final MigrationCoordinator migrations;
    private final Clock clock;
    private final String owner = "repair:" + UUID.randomUUID();
    private ResourceId cursor;

    public BackendMaintenance(
            TenantWorkDirectory tenants,
            OutboxRelay relay,
            IngestionWorkerControl workers,
            IngestionResultHandler results,
            ModelCallService calls,
            ConversationApi conversations,
            DeletionCoordinator deletion,
            MigrationCoordinator migrations,
            Clock clock) {
        this.tenants = tenants;
        this.relay = relay;
        this.workers = workers;
        this.results = results;
        this.calls = calls;
        this.conversations = conversations;
        this.deletion = deletion;
        this.migrations = migrations;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${CSKB_MAINTENANCE_DELAY_MS:1000}", initialDelay = 3000)
    public void tick() {
        List<ResourceId> batch;
        try {
            batch = tenants.after(cursor, 10);
        } catch (RuntimeException error) {
            failed("tenant_scan");
            return;
        }
        if (batch.isEmpty()) {
            cursor = null;
            return;
        }
        for (var tenant : batch) {
            var context = context(tenant, RequestContext.Origin.JOB);
            try (var ignored = ExecutionContexts.open(context)) {
                run("outbox", () -> relay.run(context, 1));
                run("job_rescue", () -> workers.rescue(context, 10));
                run("manifest_validation", () -> results.validateDue(context, 5));
                run("model_recovery", () -> calls.recoverExpired(context.tenant(), 20));
                run(
                        "turn_recovery",
                        () ->
                                conversations.interruptExpired(
                                        context, clock.instant().minusSeconds(90), 10));
                run("upload_expiry", () -> deletion.expireUnconfirmedUploads(context, 10));
                run("deletion", () -> deletion.runDue(context, owner, 5));
                run("migration_freeze", () -> migrations.releaseExpiredFreeze(context));
            }
            cursor = tenant;
        }
    }

    public static ExecutionContext context(ResourceId tenant, RequestContext.Origin origin) {
        String trace = UUID.randomUUID().toString().replace("-", "");
        return new ExecutionContext(
                new RequestContext(
                        UUID.randomUUID().toString(), trace, trace.substring(0, 16), origin),
                new TenantContext(tenant, null));
    }

    private void run(String operation, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException error) {
            failed(operation);
        }
    }

    private void failed(String operation) {
        LOG.atWarn().addKeyValue("operation", operation).log("maintenance.failed");
    }
}
