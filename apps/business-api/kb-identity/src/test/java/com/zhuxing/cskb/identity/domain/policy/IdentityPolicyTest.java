package com.zhuxing.cskb.identity.domain.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.identity.domain.model.TenantMember;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class IdentityPolicyTest {
    private TenantMember member(String status, long version) {
        return new TenantMember(
                new ResourceId("1301"),
                new ResourceId("1001"),
                "fixture",
                "fixture",
                status,
                version,
                Instant.EPOCH);
    }

    @Test
    void lastActiveAdministratorCannotBeDisabledOrDemoted() {
        var policy = new TenantAdminPolicy();
        assertThrows(
                BusinessException.class, () -> policy.requireRetainedAdministrator(true, false, 1));
        assertThrows(
                BusinessException.class, () -> policy.requireRetainedAdministrator(true, false, 0));
        assertDoesNotThrow(() -> policy.requireRetainedAdministrator(true, false, 2));
        assertDoesNotThrow(() -> policy.requireRetainedAdministrator(true, true, 1));
        assertDoesNotThrow(() -> policy.requireRetainedAdministrator(false, false, 1));
    }

    @Test
    void staleVersionsAndNonActiveDisableTargetsAreRejected() {
        var policy = new MemberTransitionPolicy();
        assertThrows(
                BusinessException.class, () -> policy.requireVersion(member("ACTIVE", 2), 1, true));
        for (String status : new String[] {"INVITED", "DISABLED"})
            assertThrows(
                    BusinessException.class,
                    () -> policy.requireVersion(member(status, 1), 1, true));
        assertDoesNotThrow(() -> policy.requireVersion(member("ACTIVE", 1), 1, true));
    }

    @Test
    void invitedMembersCanReceiveRolesButDisabledMembersCannot() {
        var policy = new MemberTransitionPolicy();
        assertDoesNotThrow(() -> policy.requireVersion(member("INVITED", 1), 1, false));
        assertThrows(
                BusinessException.class,
                () -> policy.requireVersion(member("DISABLED", 1), 1, false));
    }

    @Test
    void existingActiveMembershipCannotBeReinvited() {
        var policy = new MemberTransitionPolicy();
        assertThrows(BusinessException.class, () -> policy.requireInvitable("ACTIVE"));
        assertDoesNotThrow(() -> policy.requireInvitable("INVITED"));
        assertDoesNotThrow(() -> policy.requireInvitable("DISABLED"));
    }
}
