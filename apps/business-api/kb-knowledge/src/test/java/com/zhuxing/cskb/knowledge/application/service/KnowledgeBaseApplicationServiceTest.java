package com.zhuxing.cskb.knowledge.application.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.common.id.ResourceId;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class KnowledgeBaseApplicationServiceTest {
    private static final ResourceId TENANT_ID = new ResourceId("1000");
    private static final ResourceId OWNER_ID = new ResourceId("1301");
    private static final ResourceId TARGET_ID = new ResourceId("1302");
    private static final ResourceId KB_ID = new ResourceId("1400");

    @Mock private KnowledgeBaseGateway repository;
    @Mock private EvidenceAuthorization authorization;
    @Mock private KbMembershipRepository memberships;
    @Mock private KnowledgeAuditGateway audit;
    @Mock private IdGenerator ids;

    private KnowledgeBaseApplicationService service;

    @BeforeEach
    void setUp() {
        service =
                new KnowledgeBaseApplicationService(
                        repository, authorization, memberships, new LastOwnerPolicy(), audit, ids);
        when(memberships.lockActiveTenant(TENANT_ID)).thenReturn(true);
        when(memberships.lockActiveKnowledgeBase(TENANT_ID, KB_ID)).thenReturn(true);
        when(memberships.lockActiveMember(TENANT_ID, TARGET_ID)).thenReturn(true);
        when(authorization.requireKbRole(TENANT_ID, OWNER_ID, KB_ID, KbCapability.MANAGE_MEMBERS))
                .thenReturn(KbAccess.OWNER);
    }

    @Test
    void changingMemberRolePersistsVersionAndInvalidatesAuthorizationState() {
        KbMembership current = new KbMembership(TENANT_ID, KB_ID, TARGET_ID, KbRole.EDITOR, 4);
        KnowledgeBaseFacade.Member expected =
                new KnowledgeBaseFacade.Member(TARGET_ID, KB_ID, "Editor", KbAccess.VIEWER);
        when(memberships.findForUpdate(TENANT_ID, KB_ID, TARGET_ID)).thenReturn(current);
        when(repository.findMember(TENANT_ID, KB_ID, TARGET_ID)).thenReturn(expected);

        KnowledgeBaseFacade.Member result =
                service.putMember(TENANT_ID, OWNER_ID, KB_ID, TARGET_ID, KbAccess.VIEWER);

        assertEquals(expected, result);
        InOrder order = inOrder(memberships, authorization, audit, repository);
        order.verify(memberships).lockActiveTenant(TENANT_ID);
        order.verify(memberships).lockActiveKnowledgeBase(TENANT_ID, KB_ID);
        order.verify(authorization)
                .requireKbRole(TENANT_ID, OWNER_ID, KB_ID, KbCapability.MANAGE_MEMBERS);
        order.verify(memberships).lockActiveMember(TENANT_ID, TARGET_ID);
        order.verify(memberships).findForUpdate(TENANT_ID, KB_ID, TARGET_ID);
        order.verify(memberships)
                .changeRole(
                        new KbMembership(TENANT_ID, KB_ID, TARGET_ID, KbRole.VIEWER, 4), OWNER_ID);
        order.verify(memberships).incrementAclAndTenantEpoch(TENANT_ID, KB_ID, OWNER_ID);
        order.verify(audit).memberRoleChanged(TENANT_ID, OWNER_ID, KB_ID);
        order.verify(repository).findMember(TENANT_ID, KB_ID, TARGET_ID);
    }

    @Test
    void finalOwnerCannotBeDemotedAndNoMutationIsAttempted() {
        when(memberships.findForUpdate(TENANT_ID, KB_ID, TARGET_ID))
                .thenReturn(new KbMembership(TENANT_ID, KB_ID, TARGET_ID, KbRole.OWNER, 2));
        when(memberships.countActiveOwners(TENANT_ID, KB_ID)).thenReturn(1);

        assertThrows(
                BusinessException.class,
                () -> service.putMember(TENANT_ID, OWNER_ID, KB_ID, TARGET_ID, KbAccess.EDITOR));

        verify(memberships, never())
                .changeRole(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(memberships, never())
                .insert(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(memberships, never())
                .incrementAclAndTenantEpoch(
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
        verify(audit, never())
                .memberRoleChanged(
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
    }

    @Test
    void unchangedRoleReturnsCurrentMemberWithoutChangingAclOrAudit() {
        KnowledgeBaseFacade.Member expected =
                new KnowledgeBaseFacade.Member(TARGET_ID, KB_ID, "Editor", KbAccess.EDITOR);
        when(memberships.findForUpdate(TENANT_ID, KB_ID, TARGET_ID))
                .thenReturn(new KbMembership(TENANT_ID, KB_ID, TARGET_ID, KbRole.EDITOR, 5));
        when(repository.findMember(TENANT_ID, KB_ID, TARGET_ID)).thenReturn(expected);

        KnowledgeBaseFacade.Member result =
                service.putMember(TENANT_ID, OWNER_ID, KB_ID, TARGET_ID, KbAccess.EDITOR);

        assertEquals(expected, result);
        verify(memberships, never())
                .changeRole(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(memberships, never()).incrementAclAndTenantEpoch(TENANT_ID, KB_ID, OWNER_ID);
        verify(audit, never()).memberRoleChanged(TENANT_ID, OWNER_ID, KB_ID);
    }
}
