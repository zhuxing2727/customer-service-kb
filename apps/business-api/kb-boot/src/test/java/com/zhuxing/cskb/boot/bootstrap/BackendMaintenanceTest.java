package com.zhuxing.cskb.boot.bootstrap;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.ConversationApi;
import com.zhuxing.cskb.governance.api.ModelCallService;
import com.zhuxing.cskb.ingestion.api.*;
import com.zhuxing.cskb.platform.infrastructure.messaging.OutboxRelay;
import com.zhuxing.cskb.platform.infrastructure.persistence.TenantWorkDirectory;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class BackendMaintenanceTest {
    @Test
    void watchdogLeavesTheGenerationWindowForNewTurns() {
        var now = Instant.parse("2026-12-10T04:00:00Z");
        var tenants = mock(TenantWorkDirectory.class);
        when(tenants.after(null, 10)).thenReturn(List.of(new ResourceId("1000")));
        var conversations = mock(ConversationApi.class);
        var maintenance =
                new BackendMaintenance(
                        tenants,
                        mock(OutboxRelay.class),
                        mock(IngestionWorkerControl.class),
                        mock(IngestionResultHandler.class),
                        mock(ModelCallService.class),
                        conversations,
                        mock(DeletionCoordinator.class),
                        mock(MigrationCoordinator.class),
                        Clock.fixed(now, ZoneOffset.UTC));

        maintenance.tick();

        verify(conversations).interruptExpired(any(), eq(now.minusSeconds(90)), eq(10));
    }
}
