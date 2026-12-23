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

class TenantSqlBootstrapTest {
    private static final String ID =
            "com.zhuxing.cskb.identity.infrastructure.persistence.mapper.TenantMemberMapper.";
    private static final String INDEX_BUILD_ID =
            "com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.IndexBuildMapper.";

    private BoundSql candidateQuery(String name, Map<String, String> parameters) throws Exception {
        var config = new Configuration();
        var mapped =
                new MappedStatement.Builder(
                                config,
                                INDEX_BUILD_ID + name,
                                new StaticSqlSource(
                                        config,
                                        "SELECT c.id FROM document_chunks c"
                                                + " JOIN tenants t ON t.id = c.tenant_id"
                                                + " JOIN model_profiles mp ON mp.tenant_id = t.id"
                                                + " AND mp.id = t.active_embedding_profile_id"
                                                + " WHERE c.tenant_id = ? AND t.status = 'ACTIVE'"
                                                + " AND t.retrieval_generation = ? AND 1 = 0",
                                        java.util.List.of(
                                                new ParameterMapping.Builder(
                                                                config, "tenantId", String.class)
                                                        .build(),
                                                new ParameterMapping.Builder(
                                                                config, "generation", String.class)
                                                        .build())),
                                SqlCommandType.SELECT)
                        .build();
        var bound = mapped.getBoundSql(parameters);
        new TenantSqlInterceptor()
                .beforeQuery(null, mapped, parameters, RowBounds.DEFAULT, null, bound);
        return bound;
    }

    @Test
    void candidateTenantControlRejectsMissingAndForeignTenantParameters() throws Exception {
        try (var ignored =
                ExecutionContexts.open(
                        new ExecutionContext(
                                Correlation.create(RequestContext.Origin.JOB, "h5-scope", null),
                                new TenantContext(new ResourceId("1000"), null)))) {
            for (var parameters :
                    java.util.List.of(
                            Map.<String, String>of("generation", "g1"),
                            Map.of("tenantId", "2000", "generation", "g1"))) {
                var failure =
                        assertThrows(
                                IllegalStateException.class,
                                () -> candidateQuery("authoritativeCandidates", parameters));
                assertEquals("TENANT_CONTROL_SCOPE_MISMATCH", failure.getMessage());
            }
        }
    }

    @Test
    void candidateSameTenantQueryParsesAndRetainsScopedTablePredicates() throws Exception {
        try (var ignored =
                ExecutionContexts.open(
                        new ExecutionContext(
                                Correlation.create(RequestContext.Origin.JOB, "h5-parse", null),
                                new TenantContext(new ResourceId("1000"), null)))) {
            String sql =
                    candidateQuery(
                                    "authoritativeCandidates",
                                    Map.of("tenantId", "1000", "generation", "g1"))
                            .getSql();
            assertTrue(sql.contains("c.tenant_id = 1000"), sql);
            assertTrue(sql.contains("mp.tenant_id = 1000"), sql);
            assertFalse(sql.contains("t.tenant_id"), sql);
            assertTrue(sql.contains("1 = 0"), sql);
            var failure =
                    assertThrows(
                            IllegalStateException.class,
                            () ->
                                    candidateQuery(
                                            "unregisteredCandidates",
                                            Map.of("tenantId", "1000", "generation", "g1")));
            assertEquals("SQL_TABLE_REQUIRES_EXPLICIT_PLATFORM_PORT", failure.getMessage());
        }
    }

    @Test
    void candidateTenantControlStillRequiresExecutionContext() {
        assertThrows(
                IllegalStateException.class,
                () ->
                        candidateQuery(
                                "authoritativeCandidates",
                                Map.of("tenantId", "1000", "generation", "g1")));
    }

    private MappedStatement statement(String name, SqlCommandType kind) {
        var config = new Configuration();
        return new MappedStatement.Builder(
                        config, ID + name, new StaticSqlSource(config, "SELECT 1"), kind)
                .build();
    }

    private void query(String name, SqlCommandType kind, Map<String, String> parameters)
            throws Exception {
        var mapped = statement(name, kind);
        new TenantSqlInterceptor()
                .beforeQuery(
                        null,
                        mapped,
                        parameters,
                        RowBounds.DEFAULT,
                        null,
                        mapped.getBoundSql(parameters));
    }

    @Test
    void ownTenantBootstrapRequiresAnExplicitAccountIdentity() throws Exception {
        query("findOwnTenants", SqlCommandType.SELECT, Map.of("userId", "1001"));
        for (var params :
                java.util.List.of(
                        Map.<String, String>of(),
                        Map.of("userId", "0"),
                        Map.of("userId", "arbitrary")))
            assertThrows(
                    IllegalStateException.class,
                    () -> query("findOwnTenants", SqlCommandType.SELECT, params));
    }

    @Test
    void invitationBootstrapRequiresAFullDigest() throws Exception {
        query(
                "findInvitationByTokenHash",
                SqlCommandType.SELECT,
                Map.of("tokenHash", "a".repeat(64)));
        assertThrows(
                IllegalStateException.class,
                () ->
                        query(
                                "findInvitationByTokenHash",
                                SqlCommandType.SELECT,
                                Map.of("tokenHash", "token")));
    }

    @Test
    void bootstrapExceptionsNeverPermitWrites() {
        assertThrows(
                IllegalStateException.class,
                () -> query("findOwnTenants", SqlCommandType.UPDATE, Map.of("userId", "1001")));
    }

    @Test
    void unregisteredMapperStillRequiresTenantContext() {
        assertThrows(
                IllegalStateException.class,
                () -> query("unregistered", SqlCommandType.SELECT, Map.of("userId", "1001")));
    }

    @Test
    void globalTenantControlRejectsMissingOrDifferentTenantParameter() throws Exception {
        try (var ignored =
                ExecutionContexts.open(
                        new ExecutionContext(
                                Correlation.create(RequestContext.Origin.JOB, "scope-test", null),
                                new TenantContext(new ResourceId("1000"), null)))) {
            assertThrows(
                    IllegalStateException.class,
                    () ->
                            query(
                                    "lockActiveTenant",
                                    SqlCommandType.SELECT,
                                    Map.of("tenantId", "2000")));
            assertThrows(
                    IllegalStateException.class,
                    () -> query("lockActiveTenant", SqlCommandType.SELECT, Map.of()));
            query("lockActiveTenant", SqlCommandType.SELECT, Map.of("tenantId", "1000"));
        }
    }

    @Test
    void registeredKbAuthorizationLookupCanReadTenantStateInItsOwnScope() throws Exception {
        var configuration = new Configuration();
        String id =
                "com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.KbMemberMapper.findActiveRoleForAuthorization";
        var mapped =
                new MappedStatement.Builder(
                                configuration,
                                id,
                                new StaticSqlSource(
                                        configuration,
                                        "SELECT status FROM tenants WHERE id = 1000"),
                                SqlCommandType.SELECT)
                        .build();
        try (var ignored =
                ExecutionContexts.open(
                        new ExecutionContext(
                                Correlation.create(
                                        RequestContext.Origin.JOB, "h1-scope-test", null),
                                new TenantContext(new ResourceId("1000"), null)))) {
            var parameters = Map.of("tenantId", "1000");
            new TenantSqlInterceptor()
                    .beforeQuery(
                            null,
                            mapped,
                            parameters,
                            RowBounds.DEFAULT,
                            null,
                            mapped.getBoundSql(parameters));
            var foreign = Map.of("tenantId", "2000");
            assertThrows(
                    IllegalStateException.class,
                    () ->
                            new TenantSqlInterceptor()
                                    .beforeQuery(
                                            null,
                                            mapped,
                                            foreign,
                                            RowBounds.DEFAULT,
                                            null,
                                            mapped.getBoundSql(foreign)));
        }
    }
}
