package com.zhuxing.cskb.platform.infrastructure.tenant;

import com.baomidou.mybatisplus.core.plugins.InterceptorIgnoreHelper;
import com.baomidou.mybatisplus.core.toolkit.PluginUtils;
import com.baomidou.mybatisplus.extension.parser.JsqlParserGlobal;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Set;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.statement.*;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.update.Update;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.*;
import org.apache.ibatis.session.*;
import org.slf4j.LoggerFactory;

/** SQL parser enforces the technical tenant boundary; resource authorization remains explicit. */
public final class TenantSqlInterceptor extends TenantLineInnerInterceptor {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(TenantSqlInterceptor.class);
    private static final String KB_MEMBER_MAPPER =
            "com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.KbMemberMapper.";
    private static final String TENANT_MEMBER_MAPPER =
            "com.zhuxing.cskb.identity.infrastructure.persistence.mapper.TenantMemberMapper.";
    private static final String USER_MAPPER =
            "com.zhuxing.cskb.identity.infrastructure.persistence.mapper.UserMapper.";
    private static final String DOCUMENT_MAPPER =
            "com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.DocumentMapper.";
    private static final String MODEL_MAPPER =
            "com.zhuxing.cskb.governance.infrastructure.persistence.mapper.GovernanceModelMapper.";
    private static final String KNOWLEDGE_CONTROL_MAPPER =
            "com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.KnowledgeControlMapper.";
    private static final String INDEX_BUILD_MAPPER =
            "com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper.IndexBuildMapper.";
    private static final String CONCURRENCY_MAPPER =
            "com.zhuxing.cskb.governance.infrastructure.persistence.mapper.GovernanceConcurrencyMapper.";
    // Global slot arbitration sees only server-generated scope keys and lease metadata.
    private static final Set<String> SLOT_ARBITRATION_STATEMENTS =
            Set.of(
                    CONCURRENCY_MAPPER + "lockEnvironment",
                    CONCURRENCY_MAPPER + "activeCount",
                    CONCURRENCY_MAPPER + "deleteExpired");
    private static final Set<String> BOOTSTRAP_READS =
            Set.of(
                    TENANT_MEMBER_MAPPER + "findOwnTenants",
                    TENANT_MEMBER_MAPPER + "findInvitationByTokenHash");
    private static final Set<String> TENANT_CONTROL_STATEMENTS =
            Set.of(
                    KB_MEMBER_MAPPER + "findActiveRoleForAuthorization",
                    KB_MEMBER_MAPPER + "lockActiveTenant",
                    KB_MEMBER_MAPPER + "incrementTenantEpoch",
                    TENANT_MEMBER_MAPPER + "lockActiveTenant",
                    TENANT_MEMBER_MAPPER + "incrementTenantEpoch",
                    TENANT_MEMBER_MAPPER + "findMembership",
                    TENANT_MEMBER_MAPPER + "currentTenant",
                    DOCUMENT_MAPPER + "tenant",
                    DOCUMENT_MAPPER + "lockTenant",
                    DOCUMENT_MAPPER + "bumpEpochs",
                    KNOWLEDGE_CONTROL_MAPPER + "control",
                    KNOWLEDGE_CONTROL_MAPPER + "target",
                    KNOWLEDGE_CONTROL_MAPPER + "switchActive",
                    INDEX_BUILD_MAPPER + "authoritativeCandidates",
                    MODEL_MAPPER + "readPolicy",
                    MODEL_MAPPER + "lockPolicy",
                    MODEL_MAPPER + "updatePolicy");
    private static final Set<String> USER_DIRECTORY_STATEMENTS =
            Set.of(
                    KB_MEMBER_MAPPER + "listMembers",
                    KB_MEMBER_MAPPER + "findActiveMember",
                    TENANT_MEMBER_MAPPER + "findMember",
                    TENANT_MEMBER_MAPPER + "findMemberForUser",
                    TENANT_MEMBER_MAPPER + "findMemberListUpperBound",
                    TENANT_MEMBER_MAPPER + "listMemberRows",
                    USER_MAPPER + "lockByLogin",
                    USER_MAPPER + "lockById",
                    USER_MAPPER + "insertAccount",
                    USER_MAPPER + "incrementVersion",
                    USER_MAPPER + "setAcceptedPassword");
    private static final Set<String> PERMISSION_DIRECTORY_STATEMENTS =
            Set.of(
                    TENANT_MEMBER_MAPPER + "permissions",
                    TENANT_MEMBER_MAPPER + "rolePermissions",
                    TENANT_MEMBER_MAPPER + "isManager");
    private static final ThreadLocal<String> ACTIVE_STATEMENT = new ThreadLocal<>();
    private static final Set<String> SCOPED =
            Set.of(
                    "tenant_members",
                    "roles",
                    "role_permissions",
                    "member_roles",
                    "knowledge_bases",
                    "kb_members",
                    "file_objects",
                    "documents",
                    "document_versions",
                    "ingest_jobs",
                    "document_manifests",
                    "document_chunks",
                    "chat_sessions",
                    "chat_turns",
                    "chat_messages",
                    "message_citations",
                    "message_feedback",
                    "outbox_events",
                    "inbox_events",
                    "audit_events",
                    "model_profiles",
                    "model_usage",
                    "quota_policies",
                    "api_idempotency_records",
                    "model_call_reservations",
                    "concurrency_leases",
                    "deletion_requests",
                    "deletion_steps",
                    "embedding_migrations",
                    "index_builds",
                    "turn_sources");

    public TenantSqlInterceptor() {
        super(
                new TenantLineHandler() {
                    public net.sf.jsqlparser.expression.Expression getTenantId() {
                        return new LongValue(ExecutionContexts.requireTenant().tenantId().value());
                    }

                    public boolean ignoreTable(String name) {
                        String normalized = name.replace("`", "").toLowerCase(Locale.ROOT);
                        String activeStatement = ACTIVE_STATEMENT.get();
                        if (activeStatement != null
                                && normalized.equals("concurrency_leases")
                                && SLOT_ARBITRATION_STATEMENTS.contains(activeStatement))
                            return true;
                        if (normalized.equals("tenants")) {
                            if (activeStatement != null
                                    && TENANT_CONTROL_STATEMENTS.contains(activeStatement)) {
                                return true;
                            }
                            throw new IllegalStateException(
                                    "SQL_TABLE_REQUIRES_EXPLICIT_PLATFORM_PORT");
                        }
                        if (normalized.equals("users")) {
                            if (activeStatement != null
                                    && USER_DIRECTORY_STATEMENTS.contains(activeStatement)) {
                                return true;
                            }
                            throw new IllegalStateException(
                                    "SQL_TABLE_REQUIRES_EXPLICIT_PLATFORM_PORT");
                        }
                        if (normalized.equals("permissions")) {
                            if (activeStatement != null
                                    && PERMISSION_DIRECTORY_STATEMENTS.contains(activeStatement))
                                return true;
                            throw new IllegalStateException(
                                    "SQL_TABLE_REQUIRES_EXPLICIT_PLATFORM_PORT");
                        }
                        if (!SCOPED.contains(normalized)) {
                            throw new IllegalStateException(
                                    "SQL_TABLE_REQUIRES_EXPLICIT_PLATFORM_PORT");
                        }
                        return false;
                    }
                });
    }

    private void check(MappedStatement statement) {
        if (InterceptorIgnoreHelper.willIgnoreTenantLine(statement.getId()))
            throw new IllegalStateException("TENANT_INTERCEPTOR_BYPASS_REJECTED");
        if (!BOOTSTRAP_READS.contains(statement.getId())) ExecutionContexts.requireTenant();
    }

    @Override
    public void beforeQuery(
            Executor executor,
            MappedStatement ms,
            Object parameter,
            RowBounds bounds,
            ResultHandler handler,
            BoundSql sql)
            throws SQLException {
        check(ms);
        if (BOOTSTRAP_READS.contains(ms.getId())) {
            validateBootstrap(ms, parameter);
            return;
        }
        validateTenantControl(ms, parameter);
        String previous = ACTIVE_STATEMENT.get();
        ACTIVE_STATEMENT.set(ms.getId());
        try {
            super.beforeQuery(executor, ms, parameter, bounds, handler, sql);
        } finally {
            restoreStatement(previous);
        }
    }

    @Override
    public void beforeUpdate(Executor executor, MappedStatement ms, Object parameter) {
        check(ms);
        validateTenantControl(ms, parameter);
    }

    @Override
    public void beforePrepare(StatementHandler sh, Connection connection, Integer timeout) {
        var statement = PluginUtils.mpStatementHandler(sh).mappedStatement();
        check(statement);
        if (BOOTSTRAP_READS.contains(statement.getId())) return;
        String previous = ACTIVE_STATEMENT.get();
        ACTIVE_STATEMENT.set(statement.getId());
        try {
            super.beforePrepare(sh, connection, timeout);
        } finally {
            restoreStatement(previous);
        }
    }

    private static void validateBootstrap(MappedStatement statement, Object parameter) {
        if (statement.getSqlCommandType() != SqlCommandType.SELECT
                || !(parameter instanceof java.util.Map<?, ?> parameters))
            throw new IllegalStateException("BOOTSTRAP_QUERY_REQUIRES_BOUND_IDENTITY");
        String key = statement.getId().endsWith("findOwnTenants") ? "userId" : "tokenHash";
        Object value = parameters.get(key);
        String pattern = key.equals("userId") ? "[1-9][0-9]{0,19}" : "[0-9a-f]{64}";
        if (!(value instanceof String text) || !text.matches(pattern))
            throw new IllegalStateException("BOOTSTRAP_QUERY_REQUIRES_BOUND_IDENTITY");
    }

    private static void validateTenantControl(MappedStatement statement, Object parameter) {
        if (SLOT_ARBITRATION_STATEMENTS.contains(statement.getId())) {
            Object scope =
                    parameter instanceof java.util.Map<?, ?> parameters
                            ? parameters.get("scopeKey")
                            : null;
            var context = ExecutionContexts.requireTenant();
            if (!(scope instanceof String key)
                    || !(key.matches("environment:[A-Za-z0-9_-]{1,64}")
                            || key.equals("tenant:" + context.tenantId().value())
                            || (context.memberId() != null
                                    && key.equals("member:" + context.memberId().value()))))
                throw new IllegalStateException("SLOT_ARBITRATION_SCOPE_MISMATCH");
        }
        if (!TENANT_CONTROL_STATEMENTS.contains(statement.getId())) return;
        Object tenantId =
                parameter instanceof java.util.Map<?, ?> parameters
                        ? parameters.get("tenantId")
                        : null;
        if (tenantId == null
                || !ExecutionContexts.requireTenant()
                        .tenantId()
                        .value()
                        .equals(tenantId.toString()))
            throw new IllegalStateException("TENANT_CONTROL_SCOPE_MISMATCH");
    }

    private static void restoreStatement(String previous) {
        if (previous == null) {
            ACTIVE_STATEMENT.remove();
        } else {
            ACTIVE_STATEMENT.set(previous);
        }
    }

    @Override
    public String parserSingle(String sql, Object obj) {
        ExecutionContexts.requireTenant();
        try {
            var statements = JsqlParserGlobal.parseStatements(sql).getStatements();
            if (statements.size() != 1)
                throw new IllegalStateException("SQL_MULTI_STATEMENT_REJECTED");
            return processParser(statements.getFirst(), 0, sql, obj);
        } catch (net.sf.jsqlparser.JSQLParserException error) {
            LOG.atWarn()
                    .addKeyValue("statementId", ACTIVE_STATEMENT.get())
                    .log("tenant_sql.parse_rejected");
            throw new IllegalStateException("SQL_PARSE_REJECTED");
        }
    }

    @Override
    public String parserMulti(String sql, Object obj) {
        return parserSingle(sql, obj);
    }

    @Override
    public net.sf.jsqlparser.expression.Expression buildTableExpression(
            net.sf.jsqlparser.schema.Table table,
            net.sf.jsqlparser.expression.Expression where,
            String segment) {
        if (table.getSchemaName() != null)
            throw new IllegalStateException("CROSS_SCHEMA_SQL_REJECTED");
        return super.buildTableExpression(table, where, segment);
    }

    @Override
    protected String processParser(Statement statement, int index, String sql, Object obj) {
        if (!(statement instanceof Select
                || statement instanceof Insert
                || statement instanceof Update
                || statement instanceof Delete))
            throw new IllegalStateException("SQL_OPERATION_REJECTED");
        return super.processParser(statement, index, sql, obj);
    }

    @Override
    protected void processInsert(Insert insert, int index, String sql, Object obj) {
        if (insert.getTable().getSchemaName() != null)
            throw new IllegalStateException("CROSS_SCHEMA_SQL_REJECTED");
        if (insert.getColumns() == null
                || insert.getColumns().stream()
                        .anyMatch(
                                c ->
                                        c.getColumnName()
                                                .replace("`", "")
                                                .equalsIgnoreCase("tenant_id")))
            throw new IllegalStateException("TENANT_COLUMN_IS_SERVER_OWNED");
        if (insert.getDuplicateUpdateSets() != null && !insert.getDuplicateUpdateSets().isEmpty())
            throw new IllegalStateException("UPSERT_REQUIRES_DOMAIN_PORT");
        super.processInsert(insert, index, sql, obj);
    }

    @Override
    protected void processUpdate(Update update, int index, String sql, Object obj) {
        if ((update.getJoins() != null && !update.getJoins().isEmpty())
                || (update.getStartJoins() != null && !update.getStartJoins().isEmpty())
                || update.getFromItem() != null)
            throw new IllegalStateException("MULTI_TABLE_WRITE_REQUIRES_DOMAIN_PORT");
        if (update.getUpdateSets().stream()
                .flatMap(s -> s.getColumns().stream())
                .anyMatch(c -> c.getColumnName().replace("`", "").equalsIgnoreCase("tenant_id")))
            throw new IllegalStateException("TENANT_COLUMN_IS_SERVER_OWNED");
        super.processUpdate(update, index, sql, obj);
    }
}
