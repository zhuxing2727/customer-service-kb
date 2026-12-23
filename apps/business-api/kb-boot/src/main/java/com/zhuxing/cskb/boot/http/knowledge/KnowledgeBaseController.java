package com.zhuxing.cskb.boot.http.knowledge;

import com.zhuxing.cskb.boot.http.RequestMetadataProvider;
import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import com.zhuxing.cskb.boot.security.TenantAccess;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.validation.InputLimits;
import com.zhuxing.cskb.knowledge.api.KbAccess;
import com.zhuxing.cskb.knowledge.api.KnowledgeBaseFacade;
import java.time.Clock;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name = "CSKB_AUTH_ENABLED", havingValue = "true")
public class KnowledgeBaseController {
    public record KnowledgeBaseDto(
            ResourceId kbId,
            String name,
            String description,
            String status,
            long rowVersion,
            List<String> permissions) {}

    public record PageDto(List<KnowledgeBaseDto> items, String nextCursor) {}

    public record MemberDto(
            ResourceId memberId, ResourceId kbId, String displayName, KbAccess kbRole) {}

    public record MemberPageDto(List<MemberDto> items, String nextCursor) {}

    public record CreateRequest(String name, String description) {}

    public record UpdateRequest(String name, String description, long rowVersion) {}

    public record RoleRequest(KbAccess kbRole) {}

    private final KnowledgeBaseFacade knowledge;
    private final Clock clock;
    private final RequestMetadataProvider requestMetadata;

    public KnowledgeBaseController(
            KnowledgeBaseFacade knowledge, Clock clock, RequestMetadataProvider requestMetadata) {
        this.knowledge = knowledge;
        this.clock = clock;
        this.requestMetadata = requestMetadata;
    }

    private TenantContext tenant() {
        return TenantAccess.current();
    }

    private <T> ApiEnvelope<T> ok(T value) {
        return ApiEnvelope.success(value, requestMetadata.requestId(), clock);
    }

    private static KnowledgeBaseDto dto(KnowledgeBaseFacade.KnowledgeBase kb) {
        return new KnowledgeBaseDto(
                kb.kbId(),
                kb.name(),
                kb.description(),
                kb.status(),
                kb.rowVersion(),
                kb.permissions());
    }

    @GetMapping("/api/v1/knowledge-bases")
    public ApiEnvelope<PageDto> list(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        var scope = tenant();
        var page =
                knowledge.list(
                        scope.tenantId(),
                        scope.memberId(),
                        keyword,
                        cursor,
                        InputLimits.pageSize(pageSize));
        return ok(
                new PageDto(
                        page.items().stream().map(KnowledgeBaseController::dto).toList(),
                        page.nextCursor()));
    }

    @PostMapping("/api/v1/knowledge-bases")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiEnvelope<KnowledgeBaseDto> create(@RequestBody CreateRequest request) {
        var scope = tenant();
        var result =
                knowledge.create(
                        scope.tenantId(),
                        scope.memberId(),
                        scope.permissions(),
                        new KnowledgeBaseFacade.Create(request.name(), request.description()));
        return ok(dto(result));
    }

    @GetMapping("/api/v1/knowledge-bases/{kbId}")
    public ApiEnvelope<KnowledgeBaseDto> get(@PathVariable String kbId) {
        var scope = tenant();
        return ok(dto(knowledge.get(scope.tenantId(), scope.memberId(), new ResourceId(kbId))));
    }

    @PatchMapping("/api/v1/knowledge-bases/{kbId}")
    public ApiEnvelope<KnowledgeBaseDto> update(
            @PathVariable String kbId, @RequestBody UpdateRequest request) {
        var scope = tenant();
        return ok(
                dto(
                        knowledge.update(
                                scope.tenantId(),
                                scope.memberId(),
                                new ResourceId(kbId),
                                new KnowledgeBaseFacade.Update(
                                        request.name(),
                                        request.description(),
                                        request.rowVersion()))));
    }

    @GetMapping("/api/v1/knowledge-bases/{kbId}/members")
    public ApiEnvelope<MemberPageDto> members(
            @PathVariable String kbId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        var scope = tenant();
        var page =
                knowledge.members(
                        scope.tenantId(),
                        scope.memberId(),
                        new ResourceId(kbId),
                        cursor,
                        InputLimits.pageSize(pageSize));
        return ok(
                new MemberPageDto(
                        page.items().stream()
                                .map(
                                        item ->
                                                new MemberDto(
                                                        item.memberId(),
                                                        item.kbId(),
                                                        item.displayName(),
                                                        item.kbRole()))
                                .toList(),
                        page.nextCursor()));
    }

    @PutMapping("/api/v1/knowledge-bases/{kbId}/members/{memberId}")
    public ApiEnvelope<MemberDto> putMember(
            @PathVariable String kbId,
            @PathVariable String memberId,
            @RequestBody RoleRequest request) {
        var scope = tenant();
        var result =
                knowledge.putMember(
                        scope.tenantId(),
                        scope.memberId(),
                        new ResourceId(kbId),
                        new ResourceId(memberId),
                        request.kbRole());
        return ok(
                new MemberDto(
                        result.memberId(), result.kbId(), result.displayName(), result.kbRole()));
    }

    @DeleteMapping("/api/v1/knowledge-bases/{kbId}/members/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@PathVariable String kbId, @PathVariable String memberId) {
        var scope = tenant();
        knowledge.removeMember(
                scope.tenantId(), scope.memberId(), new ResourceId(kbId), new ResourceId(memberId));
    }
}
