package com.zhuxing.cskb.boot.http.conversation;

import com.zhuxing.cskb.boot.http.RequestMetadataProvider;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.ConversationApi;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
public final class ConversationController {
    private final ConversationApi api;
    private final ConversationHttpTransport transport;
    private final Clock clock;
    private final RequestMetadataProvider metadata;

    public ConversationController(
            ConversationApi api,
            ConversationHttpTransport transport,
            Clock clock,
            RequestMetadataProvider metadata) {
        this.api = api;
        this.transport = transport;
        this.clock = clock;
        this.metadata = metadata;
    }

    private ExecutionContext context() {
        return transport.context();
    }

    private <T> ApiEnvelope<T> ok(T value) {
        return ApiEnvelope.success(value, metadata.requestId(), clock);
    }

    @PostMapping("/api/v1/chat/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiEnvelope<ConversationApi.Session> create(
            @RequestBody ConversationApi.CreateSession command) {
        return ok(api.createSession(context(), command));
    }

    @GetMapping("/api/v1/chat/sessions")
    public ApiEnvelope<ConversationApi.Page<ConversationApi.Session>> sessions(
            @RequestParam(required = false) String cursor) {
        return ok(api.sessions(context(), cursor));
    }

    @GetMapping("/api/v1/chat/sessions/{sessionId}")
    public ApiEnvelope<ConversationApi.Session> session(@PathVariable String sessionId) {
        return ok(api.session(context(), new ResourceId(sessionId)));
    }

    @PatchMapping("/api/v1/chat/sessions/{sessionId}")
    public ApiEnvelope<ConversationApi.Session> rename(
            @PathVariable String sessionId, @RequestBody ConversationApi.RenameSession command) {
        return ok(api.renameSession(context(), new ResourceId(sessionId), command));
    }

    @DeleteMapping("/api/v1/chat/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiEnvelope<ConversationApi.DeletionAccepted> delete(@PathVariable String sessionId) {
        return ok(api.deleteSession(context(), new ResourceId(sessionId)));
    }

    @GetMapping("/api/v1/chat/sessions/{sessionId}/messages")
    public ApiEnvelope<ConversationApi.Page<ConversationApi.Message>> messages(
            @PathVariable String sessionId, @RequestParam(required = false) String cursor) {
        return ok(api.messages(context(), new ResourceId(sessionId), cursor));
    }

    @GetMapping("/api/v1/chat/sessions/{sessionId}/turns/by-idempotency-key")
    public ApiEnvelope<ConversationApi.Turn> byKey(
            @PathVariable String sessionId, @RequestHeader("Idempotency-Key") String key) {
        return ok(api.byKey(context(), new ResourceId(sessionId), key));
    }

    @GetMapping("/api/v1/chat/turns/{turnId}")
    public ApiEnvelope<ConversationApi.Turn> turn(@PathVariable String turnId) {
        return ok(api.turn(context(), new ResourceId(turnId)));
    }

    @PostMapping("/api/v1/chat/turns/{turnId}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiEnvelope<ConversationApi.Turn> cancel(@PathVariable String turnId) {
        return ok(api.cancel(context(), new ResourceId(turnId)));
    }

    @GetMapping("/api/v1/chat/messages/{messageId}/citations/{citationNo}")
    public ApiEnvelope<ConversationApi.Citation> citation(
            @PathVariable String messageId, @PathVariable int citationNo) {
        return ok(api.citation(context(), new ResourceId(messageId), citationNo));
    }

    @PutMapping("/api/v1/chat/messages/{messageId}/feedback")
    public ApiEnvelope<ConversationApi.Feedback> feedback(
            @PathVariable String messageId, @RequestBody ConversationApi.FeedbackCommand command) {
        return ok(api.feedback(context(), new ResourceId(messageId), command));
    }

    @PostMapping("/api/v1/chat/sessions/{sessionId}/turns")
    public StreamingResponseBody start(
            @PathVariable String sessionId,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody ConversationApi.CreateTurn command,
            HttpServletResponse response) {
        return transport.start(
                context(), new ResourceId(sessionId), key, command, this::ok, response);
    }
}
