package com.zhuxing.cskb.platform.infrastructure.persistence;

import com.zhuxing.cskb.common.id.ResourceId;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Narrow scheduler bootstrap read, without tenant content or member identity. */
public final class TenantWorkDirectory {
    private final JdbcTemplate jdbc;

    public TenantWorkDirectory(DataSource source) {
        this.jdbc = new JdbcTemplate(source);
    }

    public List<ResourceId> after(ResourceId cursor, int limit) {
        if (limit < 1 || limit > 100)
            throw new IllegalArgumentException("INVALID_TENANT_SCAN_LIMIT");
        return jdbc.query(
                "SELECT id FROM tenants WHERE id > ? ORDER BY id LIMIT ?",
                (row, index) -> new ResourceId(row.getString(1)),
                cursor == null ? "0" : cursor.value(),
                limit);
    }
}
