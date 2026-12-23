package com.zhuxing.cskb.ingestion.application.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.ingestion.api.DeletionCoordinator;
import com.zhuxing.cskb.ingestion.application.gateway.*;
import com.zhuxing.cskb.ingestion.domain.model.*;
import com.zhuxing.cskb.ingestion.domain.repository.*;
import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class DeletionWriterWaitTest {
    @Test
    void sixMinuteWriterWindowDefersDurablyWithoutExhaustingFailureBudgetOrChangingDeadline() {
        var now = Instant.parse("2026-12-07T00:00:00Z");
        var requests = mock(DeletionRequestRepository.class);
        var steps = mock(DeletionStepRepository.class);
        var effects = mock(DeletionEffects.class);
        var knowledge = mock(IngestionKnowledge.class);
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(ignored -> new SimpleTransactionStatus());
        var request = new DeletionRequest();
        request.id = "2000";
        request.tenantId = "1000";
        request.status = "RUNNING";
        request.deadlineAt = now.plusSeconds(86400);
        request.scopeSnapshotJson =
                "{\"schemaVersion\":1,\"writersExpireAt\":\"2026-12-07T00:06:00Z\"}";
        var step = new DeletionStep();
        step.id = "3000";
        step.tenantId = "1000";
        step.requestId = "2000";
        step.stepKey = "VERIFY";
        step.status = "RUNNING";
        step.attempt = 3;
        step.fencingToken = 9;
        step.leaseOwner = "test-owner";
        step.leaseExpiresAt = now.plusSeconds(60);
        when(requests.lock("1000", "2000")).thenReturn(request);
        when(steps.lock("1000", "3000")).thenReturn(step);
        when(effects.finalSweepAndVerify(any(), eq(request.scopeSnapshotJson)))
                .thenReturn(new DeletionEffects.Verification(null, false, false));
        var service =
                new DeletionApplicationService(
                        requests,
                        steps,
                        mock(IngestJobRepository.class),
                        mock(FileUploadRepository.class),
                        effects,
                        knowledge,
                        mock(IngestionIdempotency.class),
                        mock(IngestionOutbox.class),
                        () -> new ResourceId("4000"),
                        Clock.fixed(now, ZoneOffset.UTC),
                        new IngestionJson(new ObjectMapper()),
                        new TransactionTemplate(manager));
        var context =
                new ExecutionContext(
                        new RequestContext(
                                "writer-wait",
                                "a".repeat(32),
                                "b".repeat(16),
                                RequestContext.Origin.JOB),
                        new TenantContext(new ResourceId("1000"), null));
        service.execute(
                context,
                new DeletionCoordinator.Lease(
                        new ResourceId("2000"),
                        new ResourceId("3000"),
                        "VERIFY",
                        "test-owner",
                        9,
                        now.plusSeconds(60)));
        assertEquals("RETRY_WAIT", step.status);
        assertEquals(2, step.attempt);
        assertEquals(now.plusSeconds(360), step.nextRetryAt);
        assertNull(step.leaseExpiresAt);
        assertNull(step.leaseOwner);
        assertEquals("RETRY_WAIT", request.status);
        assertEquals(now.plusSeconds(86400), request.deadlineAt);
        verify(steps).save(step);
        verify(requests).save(request);
        verify(effects, never()).markDeleted(any(), anyString());
    }
}
