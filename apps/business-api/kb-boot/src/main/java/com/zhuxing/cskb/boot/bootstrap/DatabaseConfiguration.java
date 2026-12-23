package com.zhuxing.cskb.boot.bootstrap;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnExpression(
        "'${CSKB_DB_ENABLED:false}' == 'true' or '${APP_ENV:local}' == 'production' or"
                + " '${APP_ENV:local}' == 'staging'")
public class DatabaseConfiguration {
    @Bean(destroyMethod = "close")
    HikariDataSource dataSource(RuntimeSettings settings) {
        var config = new HikariConfig();
        config.setJdbcUrl(settings.databaseUrl());
        config.setUsername(settings.databaseUser());
        config.setPassword(settings.databasePassword());
        config.setPoolName("cskb-business");
        config.setMaximumPoolSize(5);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(2000);
        config.setInitializationFailTimeout(-1);
        config.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        config.setConnectionInitSql("SET time_zone = '+00:00'");
        return new HikariDataSource(config);
    }
}
