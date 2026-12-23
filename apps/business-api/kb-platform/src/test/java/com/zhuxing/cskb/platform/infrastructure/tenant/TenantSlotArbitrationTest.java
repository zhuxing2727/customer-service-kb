package com.zhuxing.cskb.platform.infrastructure.tenant;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.logging.Correlation;
import java.util.Map;
import org.apache.ibatis.builder.StaticSqlSource;
import org.apache.ibatis.mapping.*;
import org.apache.ibatis.session.*;
import org.junit.jupiter.api.Test;

class TenantSlotArbitrationTest {
    private String query(String method, String table, String key) throws Exception {
        var config = new Configuration();
        var statement =
                new MappedStatement.Builder(
                                config,
                                "com.zhuxing.cskb.governance.infrastructure.persistence.mapper.GovernanceConcurrencyMapper."
                                        + method,
                                new StaticSqlSource(
                                        config, "SELECT id FROM " + table + " WHERE scope_key = ?"),
                                SqlCommandType.SELECT)
                        .build();
        var params = Map.of("scopeKey", key);
        var sql = statement.getBoundSql(params);
        new TenantSqlInterceptor()
                .beforeQuery(null, statement, params, RowBounds.DEFAULT, null, sql);
        return sql.getSql();
    }

    private ExecutionContexts.Scope context() {
        return ExecutionContexts.open(
                new ExecutionContext(
                        Correlation.create(RequestContext.Origin.JOB, "slot-scope", null),
                        new TenantContext(new ResourceId("1000"), new ResourceId("1301"))));
    }

    @Test
    void onlyRegisteredLeaseMetadataQueriesMayArbitrateGlobalSlots() throws Exception {
        try (var ignored = context()) {
            assertFalse(
                    query("activeCount", "concurrency_leases", "environment:local")
                            .contains("tenant_id"));
            assertTrue(
                    query("ordinary", "concurrency_leases", "environment:local")
                            .contains("tenant_id"));
            assertTrue(
                    query("activeCount", "knowledge_bases", "tenant:1000").contains("tenant_id"));
            assertThrows(
                    IllegalStateException.class,
                    () -> query("activeCount", "tenants", "environment:local"));
        }
    }

    @Test
    void foreignTenantAndMemberScopeKeysAreRejectedAndContextIsRequired() throws Exception {
        assertThrows(
                IllegalStateException.class,
                () -> query("activeCount", "concurrency_leases", "environment:local"));
        try (var ignored = context()) {
            assertThrows(
                    IllegalStateException.class,
                    () -> query("activeCount", "concurrency_leases", "tenant:2000"));
            assertThrows(
                    IllegalStateException.class,
                    () -> query("deleteExpired", "concurrency_leases", "member:2301"));
            assertFalse(
                    query("lockEnvironment", "concurrency_leases", "tenant:1000")
                            .contains("tenant_id"));
            assertFalse(
                    query("activeCount", "concurrency_leases", "member:1301")
                            .contains("tenant_id"));
        }
    }
}
