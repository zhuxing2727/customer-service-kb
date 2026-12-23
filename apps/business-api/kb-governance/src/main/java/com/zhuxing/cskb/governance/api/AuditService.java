package com.zhuxing.cskb.governance.api;

/** Governance supplies the transactional adapter; there is no silent no-op implementation. */
@FunctionalInterface
public interface AuditService {
    void append(AuditEvent record);
}
