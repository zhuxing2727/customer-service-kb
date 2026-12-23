package com.zhuxing.cskb.platform.infrastructure.tenant;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.context.RequestContext;
import com.zhuxing.cskb.common.context.TenantContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.platform.api.*;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.logging.Correlation;
import org.junit.jupiter.api.Test;

class TenantSqlParserTest {
    private ExecutionContexts.Scope context() {
        return ExecutionContexts.open(
                new ExecutionContext(
                        Correlation.create(RequestContext.Origin.JOB, "parser-test", null),
                        new TenantContext(new ResourceId("1000"), null)));
    }

    @Test
    void multipleStatementsAreRejectedButSemicolonInsideLiteralIsValid() {
        try (var ignored = context()) {
            var parser = new TenantSqlInterceptor();
            assertEquals(
                    "SQL_MULTI_STATEMENT_REJECTED",
                    assertThrows(
                                    IllegalStateException.class,
                                    () ->
                                            parser.parserSingle(
                                                    "SELECT id FROM knowledge_bases; SELECT id FROM"
                                                            + " knowledge_bases",
                                                    null))
                            .getMessage());
            String sql =
                    parser.parserSingle("SELECT id FROM knowledge_bases WHERE name='a;b'", null);
            assertTrue(sql.contains("a;b"));
            assertTrue(sql.contains("tenant_id = 1000"));
        }
    }

    @Test
    void tenantColumnIsInjectedIntoBusinessInsertWhenOmitted() {
        try (var ignored = context()) {
            var parser = new TenantSqlInterceptor();
            String sql =
                    parser.parserSingle(
                            "INSERT INTO knowledge_bases(id, name) VALUES(1, 'fixture')", null);

            assertTrue(sql.contains("tenant_id"), sql);
            assertTrue(sql.contains("1000"), sql);
        }
    }

    @Test
    void tenantColumnWritesGlobalsDdlAndCrossSchemaQueriesAreRejected() {
        try (var ignored = context()) {
            var parser = new TenantSqlInterceptor();
            for (String sql :
                    java.util.List.of(
                            "INSERT INTO knowledge_bases(id,tenant_id) VALUES(1,2000)",
                            "UPDATE knowledge_bases SET tenant_id=2000 WHERE id=1",
                            "SELECT * FROM users",
                            "CREATE TABLE example(id BIGINT)",
                            "SELECT * FROM other_schema.knowledge_bases"))
                assertThrows(
                        IllegalStateException.class, () -> parser.parserSingle(sql, null), sql);
        }
    }
}
