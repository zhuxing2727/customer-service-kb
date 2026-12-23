package com.zhuxing.cskb.knowledge.domain.model;

import java.util.Set;

/** Knowledge-base roles are independent from tenant-wide roles. */
public enum KbRole {
    OWNER,
    EDITOR,
    VIEWER;

    public boolean permits(Capability capability) {
        return switch (capability) {
            case READ -> Set.of(OWNER, EDITOR, VIEWER).contains(this);
            case EDIT -> Set.of(OWNER, EDITOR).contains(this);
            case MANAGE_MEMBERS -> this == OWNER;
        };
    }

    public enum Capability {
        READ,
        EDIT,
        MANAGE_MEMBERS
    }
}
