package com.zhuxing.cskb.knowledge.domain.model;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class KbRoleTest {
    @Test
    void viewerCanReadButCannotEditOrManageMembers() {
        assertTrue(KbRole.VIEWER.permits(KbRole.Capability.READ));
        assertFalse(KbRole.VIEWER.permits(KbRole.Capability.EDIT));
        assertFalse(KbRole.VIEWER.permits(KbRole.Capability.MANAGE_MEMBERS));
    }

    @Test
    void editorCanEditButCannotManageKbMembers() {
        assertTrue(KbRole.EDITOR.permits(KbRole.Capability.READ));
        assertTrue(KbRole.EDITOR.permits(KbRole.Capability.EDIT));
        assertFalse(KbRole.EDITOR.permits(KbRole.Capability.MANAGE_MEMBERS));
    }

    @Test
    void ownerCanManageMembers() {
        assertTrue(KbRole.OWNER.permits(KbRole.Capability.MANAGE_MEMBERS));
    }
}
