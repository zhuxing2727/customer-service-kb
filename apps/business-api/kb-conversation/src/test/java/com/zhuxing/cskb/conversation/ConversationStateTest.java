package com.zhuxing.cskb.conversation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.*;
import com.zhuxing.cskb.conversation.api.*;
import com.zhuxing.cskb.conversation.application.gateway.*;
import com.zhuxing.cskb.conversation.domain.model.TurnStatus;
import com.zhuxing.cskb.conversation.domain.policy.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

class ConversationStateTest extends ConversationScenario {
    @Test
    void fullPromptDependenciesPersistEvenWhenOnlyOneIsCited() {
        var events = new ArrayList<ConversationApi.Event>();
        service.generate(context, turn, events::add);
        assertEquals(TurnStatus.COMPLETED, state.get());
        assertEquals(2, stored.get().size());
        verify(repository)
                .saveCitations(
                        eq(tenant),
                        eq(id("31")),
                        argThat(c -> c.size() == 1 && c.getFirst().number() == 1));
        assertEquals("done", events.getLast().event());
        assertTrue(((StreamEvents.Done) events.getLast().data()).persisted());
    }

    @Test
    void noPublishedKnowledgeRefusesWithoutGenerationOrRetrieval() {
        when(knowledge.snapshot(eq(context), anyList()))
                .thenReturn(
                        new ConversationKnowledgeGateway.Snapshot(1, "g1", "b".repeat(64), false));
        var events = new ArrayList<ConversationApi.Event>();
        service.generate(context, turn, events::add);
        assertEquals(TurnStatus.REFUSED, state.get());
        verifyNoInteractions(retrieval);
        verify(ai, never()).open(any(), any(), any());
        verify(execution).releaseUndispatched(context, turn);
        assertEquals(
                "NO_PUBLISHED_KNOWLEDGE",
                ((StreamEvents.Refusal) events.get(events.size() - 2).data()).reasonCode());
    }

    @Test
    void duplicateWorkerDoesNotCancelOrRedispatchOriginalRun() {
        state.set(TurnStatus.GENERATING);
        var events = new ArrayList<ConversationApi.Event>();
        service.generate(context, turn, events::add);
        assertEquals(TurnStatus.GENERATING, state.get());
        assertTrue(events.isEmpty());
        verify(ai, never()).open(any(), any(), any());
        verify(ai, never()).cancel(any(), any(), any());
    }

    @Test
    void queryFaultIsFailureNotNoEvidenceRefusal() {
        when(retrieval.search(any(), any()))
                .thenThrow(new BusinessException(ErrorCode.SEARCH_UPSTREAM_ERROR));
        var events = new ArrayList<ConversationApi.Event>();
        service.generate(context, turn, events::add);
        assertEquals(TurnStatus.FAILED, state.get());
        assertTrue(events.stream().noneMatch(e -> "refusal".equals(e.event())));
        assertEquals(
                "SEARCH_UPSTREAM_ERROR", ((StreamEvents.Error) events.getLast().data()).code());
    }

    @Test
    void revokedUnquotedSourceMasksWholeAnswer() {
        fullPromptDependenciesPersistEvenWhenOnlyOneIsCited();
        when(knowledge.recheck(eq(context), anyList(), eq(true))).thenReturn(false);
        var result = service.turn(context, turn);
        assertNull(result.content());
        assertEquals("REDACTED", result.contentStatus());
    }

    @Test
    void serviceContextResolvesOriginalBillableOwner() {
        assertEquals(member, service.requireModelCallOwner(new TenantContext(tenant, null), turn));
        var denied =
                assertThrows(
                        BusinessException.class,
                        () ->
                                service.requireModelCallOwner(
                                        new TenantContext(tenant, id("99")), turn));
        assertEquals(ErrorCode.RESOURCE_UNAVAILABLE, denied.code());
    }

    @Test
    void watchdogInterruptsWithoutCreatingOrRegenerating() {
        when(repository.expired(tenant, time, 10)).thenReturn(List.of(current()));
        var jobContext = new ExecutionContext(context.request(), new TenantContext(tenant, null));
        assertEquals(1, service.interruptExpired(jobContext, time, 10));
        assertEquals(TurnStatus.INTERRUPTED, state.get());
        verify(ai, never()).open(any(), any(), any());
        verify(execution).settle(jobContext, turn, null);
    }
}
