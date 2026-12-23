package com.zhuxing.cskb.boot.bootstrap;

import com.zhuxing.cskb.boot.security.TenantAccess;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.governance.api.*;
import com.zhuxing.cskb.governance.application.gateway.*;
import com.zhuxing.cskb.governance.application.service.*;
import com.zhuxing.cskb.governance.domain.policy.ModelCostPolicy;
import com.zhuxing.cskb.governance.domain.repository.*;
import com.zhuxing.cskb.governance.infrastructure.integration.DeploymentApprovedModelCatalog;
import com.zhuxing.cskb.governance.infrastructure.persistence.mapper.*;
import com.zhuxing.cskb.governance.infrastructure.persistence.query.MybatisGovernanceReadModel;
import com.zhuxing.cskb.governance.infrastructure.persistence.repository.*;
import com.zhuxing.cskb.platform.api.CursorCodec;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
public class GovernanceConfiguration {
    @Bean
    GovernanceAccess governanceAccess() {
        return new GovernanceAccess() {
            public void requireTenant(TenantContext context) {
                var current = TenantAccess.current();
                if (!current.tenantId().equals(context.tenantId())
                        || current.memberId() != null
                                && !current.memberId().equals(context.memberId())) {
                    throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
                }
            }

            public void requirePermission(TenantContext context, String permission) {
                requireTenant(context);
                TenantAccess.requirePermission(permission);
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean(ApprovedModelCatalog.class)
    ApprovedModelCatalog approvedModelCatalog(Environment environment) {
        return new DeploymentApprovedModelCatalog(
                environment.getProperty("CSKB_APPROVED_MODEL_CATALOG", "[]"));
    }

    @Bean
    GovernanceAudit governanceAudit(AuditService audit, IdGenerator ids, Clock clock) {
        return (context, action, type, resource) ->
                audit.append(
                        new AuditEvent(
                                ids.next(),
                                ExecutionContexts.current().withTenant(context),
                                context.memberId() == null
                                        ? AuditEvent.Actor.SERVICE
                                        : AuditEvent.Actor.MEMBER,
                                action,
                                type,
                                resource,
                                AuditEvent.Outcome.SUCCESS,
                                clock.instant()));
    }

    @Bean
    ModelPolicyRepository modelPolicyRepository(GovernanceModelMapper mapper) {
        return new MybatisModelPolicyRepository(mapper);
    }

    @Bean
    ModelLedgerRepository modelLedgerRepository(
            GovernanceCallMapper calls, GovernanceQuotaMapper quotas, GovernanceUsageMapper usage) {
        return new MybatisModelLedgerRepository(calls, quotas, usage);
    }

    @Bean
    ConcurrencyRepository governanceConcurrencyRepository(GovernanceConcurrencyMapper mapper) {
        return new MybatisConcurrencyRepository(mapper);
    }

    @Bean
    ModelGovernance modelGovernance(
            ModelPolicyRepository repository,
            GovernanceAccess access,
            ApprovedModelCatalog catalog,
            GovernanceAudit audit) {
        return new ModelGovernanceApplicationService(repository, access, catalog, audit);
    }

    @Bean
    ModelCallService modelCallService(
            ModelLedgerRepository repository,
            ModelGovernance models,
            ApprovedModelCatalog catalog,
            GovernanceAccess access,
            IdGenerator ids,
            Clock clock,
            ModelCallOwnership ownership) {
        return new ModelCallApplicationService(
                repository, models, catalog, access, new ModelCostPolicy(), ids, clock, ownership);
    }

    @Bean
    ConcurrencyLeaseService concurrencyLeaseService(
            ConcurrencyRepository repository,
            ModelLedgerRepository ledger,
            GovernanceAccess access,
            IdGenerator ids,
            Clock clock,
            Environment environment,
            ModelCallOwnership ownership) {
        return new ConcurrencyLeaseApplicationService(
                repository,
                ledger,
                access,
                ids,
                clock,
                environment.getProperty("CSKB_ENVIRONMENT", "local"),
                ownership);
    }

    @Bean
    GovernanceReadModel governanceReadModel(
            GovernanceQueryMapper mapper, CursorCodec cursors, Clock clock) {
        return new MybatisGovernanceReadModel(mapper, cursors, clock);
    }

    @Bean
    GovernanceAdministration governanceAdministration(
            ModelLedgerRepository ledger,
            GovernanceReadModel queries,
            GovernanceAccess access,
            GovernanceAudit audit,
            Clock clock) {
        return new GovernanceAdministrationApplicationService(
                ledger, queries, access, audit, clock);
    }
}
