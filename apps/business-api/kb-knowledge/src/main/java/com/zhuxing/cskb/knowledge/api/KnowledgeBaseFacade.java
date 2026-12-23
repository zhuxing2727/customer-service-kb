package com.zhuxing.cskb.knowledge.api;

import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;

/** Public application boundary for KB administration and read authorization. */
public interface KnowledgeBaseFacade {
    record KnowledgeBase(
            ResourceId kbId,
            String name,
            String description,
            String status,
            long rowVersion,
            List<String> permissions) {}

    record Page(List<KnowledgeBase> items, String nextCursor) {}

    record Member(ResourceId memberId, ResourceId kbId, String displayName, KbAccess kbRole) {}

    record MemberPage(List<Member> items, String nextCursor) {}

    record Create(String name, String description) {}

    record Update(String name, String description, long rowVersion) {}

    Page list(
            ResourceId tenantId, ResourceId memberId, String keyword, String cursor, int pageSize);

    KnowledgeBase create(
            ResourceId tenantId,
            ResourceId memberId,
            List<String> tenantPermissions,
            Create command);

    KnowledgeBase get(ResourceId tenantId, ResourceId memberId, ResourceId kbId);

    KnowledgeBase update(ResourceId tenantId, ResourceId memberId, ResourceId kbId, Update command);

    MemberPage members(
            ResourceId tenantId, ResourceId memberId, ResourceId kbId, String cursor, int pageSize);

    Member putMember(
            ResourceId tenantId,
            ResourceId memberId,
            ResourceId kbId,
            ResourceId targetMemberId,
            KbAccess kbRole);

    void removeMember(
            ResourceId tenantId, ResourceId memberId, ResourceId kbId, ResourceId targetMemberId);
}
