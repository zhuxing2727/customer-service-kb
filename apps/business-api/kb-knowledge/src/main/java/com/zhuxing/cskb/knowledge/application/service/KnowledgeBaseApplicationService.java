package com.zhuxing.cskb.knowledge.application.service;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.validation.InputLimits;
import com.zhuxing.cskb.knowledge.api.KbAccess;
import com.zhuxing.cskb.knowledge.api.KbCapability;
import com.zhuxing.cskb.knowledge.api.KnowledgeBaseFacade;
import com.zhuxing.cskb.knowledge.application.gateway.EvidenceAuthorization;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeAuditGateway;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeBaseGateway;
import com.zhuxing.cskb.knowledge.domain.model.KbMembership;
import com.zhuxing.cskb.knowledge.domain.model.KbRole;
import com.zhuxing.cskb.knowledge.domain.policy.LastOwnerPolicy;
import com.zhuxing.cskb.knowledge.domain.repository.KbMembershipRepository;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;

public class KnowledgeBaseApplicationService implements KnowledgeBaseFacade {
    private final KnowledgeBaseGateway repository;
    private final EvidenceAuthorization authorization;
    private final KbMembershipRepository memberships;
    private final LastOwnerPolicy lastOwnerPolicy;
    private final KnowledgeAuditGateway audit;
    private final IdGenerator ids;

    public KnowledgeBaseApplicationService(
            KnowledgeBaseGateway repository,
            EvidenceAuthorization authorization,
            KbMembershipRepository memberships,
            LastOwnerPolicy lastOwnerPolicy,
            KnowledgeAuditGateway audit,
            IdGenerator ids) {
        this.repository = repository;
        this.authorization = authorization;
        this.memberships = memberships;
        this.lastOwnerPolicy = lastOwnerPolicy;
        this.audit = audit;
        this.ids = ids;
    }

    @Override
    public Page list(
            ResourceId tenant, ResourceId member, String keyword, String cursor, int pageSize) {
        InputLimits.pageSize(pageSize);
        InputLimits.keyword(keyword);
        InputLimits.cursor(cursor);
        return repository.list(tenant, member, keyword, cursor, pageSize);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public KnowledgeBase create(
            ResourceId tenant, ResourceId member, List<String> tenantPermissions, Create command) {
        if (tenantPermissions == null || !tenantPermissions.contains("kb:create")) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        if (!memberships.lockActiveTenant(tenant)) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        if (!memberships.lockActiveMember(tenant, member)) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }

        ResourceId kbId = ids.next();
        Create normalized = new Create(name(command.name()), description(command.description()));
        repository.create(tenant, member, kbId, normalized);
        memberships.insert(new KbMembership(tenant, kbId, member, KbRole.OWNER, 0), member);
        memberships.incrementTenantEpoch(tenant);
        audit.knowledgeBaseCreated(tenant, member, kbId);
        return repository.get(tenant, kbId, KbRole.OWNER);
    }

    @Override
    public KnowledgeBase get(ResourceId tenant, ResourceId member, ResourceId kb) {
        KbAccess role = authorization.requireKbRole(tenant, member, kb, KbCapability.READ);
        return repository.get(tenant, kb, KbRole.valueOf(role.name()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public KnowledgeBase update(
            ResourceId tenant, ResourceId member, ResourceId kb, Update command) {
        if (command.rowVersion() < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        if (!memberships.lockActiveTenant(tenant)) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        if (!memberships.lockActiveKnowledgeBase(tenant, kb)) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        authorization.requireKbRole(tenant, member, kb, KbCapability.EDIT);
        Update normalized =
                new Update(
                        command.name() == null ? null : name(command.name()),
                        command.description() == null ? null : description(command.description()),
                        command.rowVersion());
        repository.update(tenant, member, kb, normalized);
        audit.knowledgeBaseUpdated(tenant, member, kb);
        return repository.get(tenant, kb, KbRole.OWNER);
    }

    @Override
    public MemberPage members(
            ResourceId tenant, ResourceId member, ResourceId kb, String cursor, int pageSize) {
        InputLimits.cursor(cursor);
        InputLimits.pageSize(pageSize);
        authorization.requireKbRole(tenant, member, kb, KbCapability.MANAGE_MEMBERS);
        return repository.members(tenant, kb, cursor, pageSize);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Member putMember(
            ResourceId tenant, ResourceId member, ResourceId kb, ResourceId target, KbAccess role) {
        if (role == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        if (!memberships.lockActiveTenant(tenant)) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        if (!memberships.lockActiveKnowledgeBase(tenant, kb)) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        authorization.requireKbRole(tenant, member, kb, KbCapability.MANAGE_MEMBERS);
        if (!memberships.lockActiveMember(tenant, target)) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }

        KbMembership current = memberships.findForUpdate(tenant, kb, target);
        KbRole requestedRole = KbRole.valueOf(role.name());
        if (current != null && current.role() == requestedRole) {
            return repository.findMember(tenant, kb, target);
        }

        int activeOwners =
                current != null && current.role() == KbRole.OWNER
                        ? memberships.countActiveOwners(tenant, kb)
                        : 0;
        KbRole currentRole = current == null ? null : current.role();
        if (!lastOwnerPolicy.allowsChange(currentRole, requestedRole, activeOwners)) {
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        }

        KbMembership changed =
                new KbMembership(
                        tenant,
                        kb,
                        target,
                        requestedRole,
                        current == null ? 0 : current.rowVersion());
        if (current == null) {
            memberships.insert(changed, member);
        } else {
            memberships.changeRole(changed, member);
        }
        memberships.incrementAclAndTenantEpoch(tenant, kb, member);
        audit.memberRoleChanged(tenant, member, kb);
        return repository.findMember(tenant, kb, target);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeMember(
            ResourceId tenant, ResourceId member, ResourceId kb, ResourceId target) {
        if (!memberships.lockActiveTenant(tenant)) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        if (!memberships.lockActiveKnowledgeBase(tenant, kb)) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        authorization.requireKbRole(tenant, member, kb, KbCapability.MANAGE_MEMBERS);
        KbMembership current = memberships.findForUpdate(tenant, kb, target);
        if (current == null) {
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        }
        int activeOwners =
                current.role() == KbRole.OWNER ? memberships.countActiveOwners(tenant, kb) : 0;
        if (!lastOwnerPolicy.allowsChange(current.role(), null, activeOwners)) {
            throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        }

        memberships.remove(tenant, kb, target);
        memberships.incrementAclAndTenantEpoch(tenant, kb, member);
        audit.memberRevoked(tenant, member, kb);
    }

    private static String name(String value) {
        InputLimits.text(value, 128, true);
        String result = value.strip();
        if (result.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return result;
    }

    private static String description(String value) {
        return InputLimits.text(value, 1024, false);
    }
}
