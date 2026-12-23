package com.zhuxing.cskb.knowledge.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.pagination.CursorPosition;
import com.zhuxing.cskb.common.pagination.CursorScope;
import com.zhuxing.cskb.common.pagination.CursorWindow;
import com.zhuxing.cskb.knowledge.api.KbAccess;
import com.zhuxing.cskb.knowledge.api.KnowledgeBaseFacade;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeBaseGateway;
import com.zhuxing.cskb.knowledge.domain.model.KbRole;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.KbMemberMapper;
import com.zhuxing.cskb.platform.api.CursorCodec;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class MybatisKnowledgeBaseGateway implements KnowledgeBaseGateway {
    private final KbMemberMapper mapper;
    private final CursorCodec cursors;

    public MybatisKnowledgeBaseGateway(KbMemberMapper mapper, CursorCodec cursors) {
        this.mapper = mapper;
        this.cursors = cursors;
    }

    @Override
    public KnowledgeBaseFacade.Page list(
            ResourceId tenant, ResourceId member, String keyword, String cursor, int pageSize) {
        String term = keyword == null ? null : keyword.strip();
        String fingerprint = "kb-list|" + Objects.toString(term, "").toLowerCase(Locale.ROOT);
        CursorScope scope = scope(tenant, member, fingerprint);
        CursorPosition after = null;
        CursorPosition upper;
        if (cursor == null || cursor.isBlank()) {
            KbMemberMapper.CursorRow bound =
                    mapper.findKnowledgeBaseListUpperBound(tenant.value(), member.value(), term);
            if (bound == null) {
                return new KnowledgeBaseFacade.Page(List.of(), null);
            }
            upper = position(bound);
        } else {
            CursorWindow window = cursors.decode(scope, cursor);
            after = window.after();
            upper = window.upperBound();
        }

        List<KbMemberMapper.KnowledgeBaseRow> found =
                mapper.listKnowledgeBases(
                        tenant.value(),
                        member.value(),
                        term,
                        createdAt(after),
                        itemId(after),
                        upper.createdAt(),
                        upper.id().value(),
                        pageSize + 1);
        boolean hasMore = found.size() > pageSize;
        List<KbMemberMapper.KnowledgeBaseRow> page =
                found.subList(0, Math.min(pageSize, found.size()));
        List<KnowledgeBaseFacade.KnowledgeBase> items = new ArrayList<>(page.size());
        for (KbMemberMapper.KnowledgeBaseRow row : page) {
            items.add(view(row, KbRole.valueOf(row.kbRole())));
        }

        String nextCursor = null;
        if (hasMore) {
            KbMemberMapper.KnowledgeBaseRow last = page.getLast();
            CursorPosition next = new CursorPosition(last.createdAt(), new ResourceId(last.kbId()));
            nextCursor = cursors.encode(scope, new CursorWindow(next, upper));
        }
        return new KnowledgeBaseFacade.Page(List.copyOf(items), nextCursor);
    }

    @Override
    public KnowledgeBaseFacade.KnowledgeBase create(
            ResourceId tenant,
            ResourceId member,
            ResourceId kbId,
            KnowledgeBaseFacade.Create command) {
        int inserted =
                mapper.insertKnowledgeBase(
                        kbId.value(), member.value(), command.name(), command.description());
        if (inserted != 1) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        return get(tenant, kbId, KbRole.OWNER);
    }

    @Override
    public KnowledgeBaseFacade.KnowledgeBase get(ResourceId tenant, ResourceId kbId, KbRole role) {
        KbMemberMapper.KnowledgeBaseRow row =
                mapper.findActiveKnowledgeBase(tenant.value(), kbId.value());
        if (row == null) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        return view(row, role);
    }

    @Override
    public KnowledgeBaseFacade.KnowledgeBase update(
            ResourceId tenant,
            ResourceId member,
            ResourceId kbId,
            KnowledgeBaseFacade.Update command) {
        int updated =
                mapper.updateKnowledgeBase(
                        tenant.value(),
                        kbId.value(),
                        member.value(),
                        command.name(),
                        command.description(),
                        command.description() != null,
                        command.rowVersion());
        if (updated != 1) {
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        }
        return get(tenant, kbId, KbRole.OWNER);
    }

    @Override
    public KnowledgeBaseFacade.MemberPage members(
            ResourceId tenant, ResourceId kbId, String cursor, int pageSize) {
        ResourceId actor = ExecutionContexts.requireTenant().memberId();
        CursorScope scope = scope(tenant, actor, "kb-members|" + kbId.value());
        CursorPosition after = null;
        CursorPosition upper;
        if (cursor == null || cursor.isBlank()) {
            KbMemberMapper.CursorRow bound =
                    mapper.findMemberListUpperBound(tenant.value(), kbId.value());
            if (bound == null) {
                return new KnowledgeBaseFacade.MemberPage(List.of(), null);
            }
            upper = position(bound);
        } else {
            CursorWindow window = cursors.decode(scope, cursor);
            after = window.after();
            upper = window.upperBound();
        }

        List<KbMemberMapper.MemberRow> found =
                mapper.listMembers(
                        tenant.value(),
                        kbId.value(),
                        createdAt(after),
                        itemId(after),
                        upper.createdAt(),
                        upper.id().value(),
                        pageSize + 1);
        boolean hasMore = found.size() > pageSize;
        List<KbMemberMapper.MemberRow> page = found.subList(0, Math.min(pageSize, found.size()));
        List<KnowledgeBaseFacade.Member> items = new ArrayList<>(page.size());
        for (KbMemberMapper.MemberRow row : page) {
            items.add(member(row));
        }

        String nextCursor = null;
        if (hasMore) {
            KbMemberMapper.MemberRow last = page.getLast();
            CursorPosition next = new CursorPosition(last.createdAt(), new ResourceId(last.id()));
            nextCursor = cursors.encode(scope, new CursorWindow(next, upper));
        }
        return new KnowledgeBaseFacade.MemberPage(List.copyOf(items), nextCursor);
    }

    @Override
    public KnowledgeBaseFacade.Member findMember(
            ResourceId tenant, ResourceId kbId, ResourceId memberId) {
        KbMemberMapper.MemberRow row =
                mapper.findActiveMember(tenant.value(), kbId.value(), memberId.value());
        if (row == null) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        return member(row);
    }

    private static Instant createdAt(CursorPosition position) {
        return position == null ? null : position.createdAt();
    }

    private static String itemId(CursorPosition position) {
        return position == null ? null : position.id().value();
    }

    private static CursorPosition position(KbMemberMapper.CursorRow row) {
        return new CursorPosition(row.createdAt(), new ResourceId(row.itemId()));
    }

    private static CursorScope scope(ResourceId tenant, ResourceId actor, String fingerprint) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(fingerprint.getBytes(StandardCharsets.UTF_8));
            return new CursorScope(
                    new TenantContext(tenant, actor), HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA256_UNAVAILABLE", unavailable);
        }
    }

    private static KnowledgeBaseFacade.KnowledgeBase view(
            KbMemberMapper.KnowledgeBaseRow row, KbRole role) {
        List<String> permissions =
                switch (role) {
                    case OWNER -> List.of("kb:read", "kb:edit", "kb:publish", "kb:manage-members");
                    case EDITOR -> List.of("kb:read", "kb:edit", "kb:publish");
                    case VIEWER -> List.of("kb:read");
                };
        return new KnowledgeBaseFacade.KnowledgeBase(
                new ResourceId(row.kbId()),
                row.name(),
                row.description(),
                row.status(),
                row.rowVersion(),
                permissions);
    }

    private static KnowledgeBaseFacade.Member member(KbMemberMapper.MemberRow row) {
        return new KnowledgeBaseFacade.Member(
                new ResourceId(row.memberId()),
                new ResourceId(row.kbId()),
                row.displayName(),
                KbAccess.valueOf(row.kbRole()));
    }
}
