package com.zhuxing.cskb.knowledge.application.gateway;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.api.KnowledgeBaseFacade;
import com.zhuxing.cskb.knowledge.domain.model.KbRole;

public interface KnowledgeBaseGateway {
    KnowledgeBaseFacade.Page list(
            ResourceId tenant, ResourceId member, String keyword, String cursor, int pageSize);

    KnowledgeBaseFacade.KnowledgeBase create(
            ResourceId tenant,
            ResourceId member,
            ResourceId kbId,
            KnowledgeBaseFacade.Create command);

    KnowledgeBaseFacade.KnowledgeBase get(ResourceId tenant, ResourceId kbId, KbRole role);

    KnowledgeBaseFacade.KnowledgeBase update(
            ResourceId tenant,
            ResourceId member,
            ResourceId kbId,
            KnowledgeBaseFacade.Update command);

    KnowledgeBaseFacade.MemberPage members(
            ResourceId tenant, ResourceId kbId, String cursor, int pageSize);

    KnowledgeBaseFacade.Member findMember(ResourceId tenant, ResourceId kbId, ResourceId memberId);
}
