package com.zhuxing.cskb.boot.deployment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.sql.*;
import org.flywaydb.core.Flyway;
import org.springframework.security.crypto.bcrypt.BCrypt;

/** Container administration entry point, separate from the HTTP application. */
public final class LocalDatabaseSetup {
    public static void main(String[] args) throws Exception {
        if (!"local".equals(required("APP_ENV")))
            throw new IllegalArgumentException("LOCAL_SETUP_ONLY");
        String url = required("CSKB_DB_URL");
        String user = required("CSKB_DB_USER");
        String password = required("CSKB_DB_PASSWORD");
        Flyway.configure()
                .dataSource(url, user, password)
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .baselineOnMigrate(false)
                .outOfOrder(false)
                .validateMigrationNaming(true)
                .validateOnMigrate(true)
                .load()
                .migrate();
        var mapper = new ObjectMapper();
        JsonNode profiles = mapper.readTree(Path.of("/config/models.json").toFile());
        try (Connection c = DriverManager.getConnection(url, user, password)) {
            try (var s = c.createStatement();
                    var lock = s.executeQuery("SELECT GET_LOCK('cskb.local.setup',60)")) {
                lock.next();
                if (lock.getInt(1) != 1) throw new IllegalStateException("SETUP_LOCK_TIMEOUT");
            }
            c.setAutoCommit(false);
            try {
                try (var s = c.createStatement();
                        var rs = s.executeQuery("SELECT COUNT(*) FROM tenants")) {
                    rs.next();
                    if (rs.getLong(1) > 0) {
                        for (var profile : profiles) {
                            try (var q =
                                    c.prepareStatement(
                                            "SELECT config_signature FROM model_profiles WHERE"
                                                    + " tenant_id=1000 AND id=?")) {
                                q.setString(1, profile.required("profileId").asText());
                                try (var row = q.executeQuery()) {
                                    if (!row.next()
                                            || !row.getString(1)
                                                    .equals(profile.required("signature").asText()))
                                        throw new IllegalStateException(
                                                "MODEL_CONFIGURATION_CHANGED: use a new Compose"
                                                        + " project for a fresh dataset");
                                }
                            }
                        }
                        System.out.println(
                                "Existing local data preserved; model configuration verified.");
                        c.rollback();
                        return;
                    }
                }
                String login = required("DEMO_LOGIN");
                String plain = required("DEMO_PASSWORD");
                if (!login.matches("[a-z0-9._-]{3,64}")
                        || plain.length() < 12
                        || plain.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
                    throw new IllegalArgumentException("INVALID_LOCAL_ACCOUNT");
                execute(
                        c,
                        "INSERT INTO"
                            + " tenants(id,code,name,status,timezone,retrieval_generation,retention_policy_json)"
                            + " VALUES(1000,'local','Local"
                            + " workspace','ACTIVE','Asia/Shanghai','local-v1',JSON_OBJECT('schemaVersion',1))");
                execute(
                        c,
                        "INSERT INTO roles(id,tenant_id,code,name,is_builtin,status)"
                            + " VALUES(1010,1000,'TENANT_ADMIN','Administrator',TRUE,'ACTIVE')");
                execute(
                        c,
                        "INSERT INTO role_permissions(id,tenant_id,role_id,permission_id) SELECT"
                                + " 10000+id,1000,1010,id FROM permissions");
                execute(
                        c,
                        "INSERT INTO"
                            + " users(id,login_name_normalized,display_name,password_hash,status,password_change_required)"
                            + " VALUES(1200,?,'Local administrator',?,'ACTIVE',FALSE)",
                        login,
                        BCrypt.hashpw(plain, BCrypt.gensalt(12)));
                execute(
                        c,
                        "INSERT INTO tenant_members(id,tenant_id,user_id,status,joined_at)"
                                + " VALUES(1300,1000,1200,'ACTIVE',UTC_TIMESTAMP(3))");
                execute(
                        c,
                        "INSERT INTO member_roles(id,tenant_id,member_id,role_id)"
                                + " VALUES(1350,1000,1300,1010)");
                execute(
                        c,
                        "INSERT INTO"
                            + " knowledge_bases(id,tenant_id,name,description,status,default_retrieval_profile_json,created_by,updated_by)"
                            + " VALUES(1400,1000,'客服知识库','上传并发布文档后可发起问答','ACTIVE',JSON_OBJECT('schemaVersion',1),1300,1300)");
                execute(
                        c,
                        "INSERT INTO"
                            + " kb_members(id,tenant_id,kb_id,member_id,kb_role,granted_by,granted_at)"
                            + " VALUES(1500,1000,1400,1300,'OWNER',1300,UTC_TIMESTAMP(3))");
                for (var profile : profiles) {
                    boolean embedding = "EMBEDDING".equals(profile.required("kind").asText());
                    execute(
                            c,
                            "INSERT INTO"
                                + " model_profiles(id,tenant_id,name,model_type,provider_code,model_name,endpoint_ref,secret_ref,embedding_dimension,max_input_tokens,max_output_tokens,parameters_json,data_policy_label,status,profile_revision,config_signature)"
                                + " VALUES(?,1000,?,?,'deployment',?,'deployment','MODEL_API_KEY',?,?,?,JSON_OBJECT('schemaVersion',1),'local','ACTIVE',1,?)",
                            profile.required("profileId").asText(),
                            profile.required("model").asText(),
                            profile.required("kind").asText(),
                            profile.required("model").asText(),
                            embedding ? profile.required("dimension").asInt() : null,
                            profile.required("maxInputTokens").asInt(),
                            embedding ? null : profile.required("maxOutputTokens").asInt(),
                            profile.required("signature").asText());
                }
                execute(
                        c,
                        "UPDATE tenants SET"
                            + " active_embedding_profile_id=1900,default_chat_profile_id=1910 WHERE"
                            + " id=1000");
                for (String scope : new String[] {"TENANT", "MEMBER"}) {
                    execute(
                            c,
                            "INSERT INTO"
                                + " quota_policies(id,tenant_id,scope_type,scope_id,period_start,period_end,request_limit,token_limit,cost_limit,concurrency_limit,currency,enabled)"
                                + " VALUES(?,1000,?,?,UTC_TIMESTAMP(3),DATE_ADD(UTC_TIMESTAMP(3),INTERVAL"
                                + " 10 YEAR),1000000,10000000000,1000000,10,'USD',TRUE)",
                            "TENANT".equals(scope) ? 1600 : 1601,
                            scope,
                            "TENANT".equals(scope) ? 1000 : 1300);
                }
                c.commit();
                System.out.println(
                        "Local account, explicit KB ownership, model profiles and quotas"
                                + " initialized.");
            } catch (Exception error) {
                c.rollback();
                throw error;
            }
        }
    }

    private static void execute(Connection c, String sql, Object... values) throws SQLException {
        try (var p = c.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) p.setObject(i + 1, values[i]);
            p.executeUpdate();
        }
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(key + "_REQUIRED");
        return value;
    }
}
