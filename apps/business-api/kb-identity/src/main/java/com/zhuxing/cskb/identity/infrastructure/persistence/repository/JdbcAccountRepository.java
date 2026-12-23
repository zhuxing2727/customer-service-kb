package com.zhuxing.cskb.identity.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.identity.domain.model.Account;
import com.zhuxing.cskb.identity.domain.repository.AccountRepository;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Deliberate global auth exception: fixed SQL, always constrained by login or user ID. */
public final class JdbcAccountRepository implements AccountRepository {
    private final JdbcTemplate jdbc;
    private final RowMapper<Account> mapper =
            (rs, n) ->
                    new Account(
                            new ResourceId(rs.getString("id")),
                            rs.getString("login_name_normalized"),
                            rs.getString("display_name"),
                            rs.getString("password_hash"),
                            rs.getString("status"),
                            rs.getLong("auth_version"),
                            rs.getBoolean("password_change_required"));

    public JdbcAccountRepository(DataSource dataSource) {
        jdbc = new JdbcTemplate(dataSource);
    }

    public Account byLogin(String login) {
        return jdbc
                .query("SELECT * FROM users WHERE login_name_normalized=?", mapper, login)
                .stream()
                .findFirst()
                .orElse(null);
    }

    public Account byId(ResourceId id) {
        return jdbc.query("SELECT * FROM users WHERE id=?", mapper, id.value()).stream()
                .findFirst()
                .orElse(null);
    }

    public void recordLogin(ResourceId id) {
        jdbc.update(
                "UPDATE users SET"
                    + " last_login_at=UTC_TIMESTAMP(3),updated_at=UTC_TIMESTAMP(3),row_version=row_version+1"
                    + " WHERE id=?",
                id.value());
    }

    public boolean updatePassword(ResourceId id, long version, String hash) {
        return jdbc.update(
                        "UPDATE users SET"
                            + " password_hash=?,password_changed_at=UTC_TIMESTAMP(3),password_change_required=FALSE,auth_version=auth_version+1,updated_at=UTC_TIMESTAMP(3),row_version=row_version+1"
                            + " WHERE id=? AND auth_version=? AND status='ACTIVE'",
                        hash,
                        id.value(),
                        version)
                == 1;
    }

    public boolean incrementVersion(ResourceId id, long version) {
        return jdbc.update(
                        "UPDATE users SET"
                            + " auth_version=auth_version+1,updated_at=UTC_TIMESTAMP(3),row_version=row_version+1"
                            + " WHERE id=? AND auth_version=? AND status='ACTIVE'",
                        id.value(),
                        version)
                == 1;
    }
}
