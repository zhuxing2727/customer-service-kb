package com.zhuxing.cskb.boot.bootstrap;

import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.governance.api.AuditService;
import com.zhuxing.cskb.governance.infrastructure.persistence.mapper.AuditEventMapper;
import com.zhuxing.cskb.governance.infrastructure.persistence.repository.MybatisAuditService;
import com.zhuxing.cskb.knowledge.api.KnowledgeBaseFacade;
import com.zhuxing.cskb.knowledge.application.gateway.EvidenceAuthorization;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeAuditGateway;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeBaseGateway;
import com.zhuxing.cskb.knowledge.application.service.KnowledgeBaseApplicationService;
import com.zhuxing.cskb.knowledge.domain.policy.LastOwnerPolicy;
import com.zhuxing.cskb.knowledge.domain.repository.KbMembershipRepository;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.KbMemberMapper;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.repository.MybatisEvidenceAuthorization;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.repository.MybatisKbMembershipRepository;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.repository.MybatisKnowledgeBaseGateway;
import com.zhuxing.cskb.platform.api.CursorCodec;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "CSKB_AUTH_ENABLED", havingValue = "true")
public class KnowledgeConfiguration {
    @Bean
    AuditService knowledgeAuditService(AuditEventMapper mapper) {
        return new MybatisAuditService(mapper);
    }

    @Bean
    KnowledgeAuditGateway knowledgeAuditGateway(AuditService audits, IdGenerator ids, Clock clock) {
        return new KnowledgeAuditAdapter(audits, ids, clock);
    }

    @Bean
    EvidenceAuthorization evidenceAuthorization(KbMemberMapper mapper) {
        return new MybatisEvidenceAuthorization(mapper);
    }

    @Bean
    KbMembershipRepository kbMembershipRepository(KbMemberMapper mapper, IdGenerator ids) {
        return new MybatisKbMembershipRepository(mapper, ids);
    }

    @Bean
    LastOwnerPolicy lastOwnerPolicy() {
        return new LastOwnerPolicy();
    }

    @Bean
    KnowledgeBaseGateway knowledgeBaseGateway(KbMemberMapper mapper, CursorCodec cursors) {
        return new MybatisKnowledgeBaseGateway(mapper, cursors);
    }

    @Bean
    KnowledgeBaseFacade knowledgeBaseFacade(
            KnowledgeBaseGateway repository,
            EvidenceAuthorization authorization,
            KbMembershipRepository memberships,
            LastOwnerPolicy lastOwnerPolicy,
            KnowledgeAuditGateway audit,
            IdGenerator ids) {
        return new KnowledgeBaseApplicationService(
                repository, authorization, memberships, lastOwnerPolicy, audit, ids);
    }
}
