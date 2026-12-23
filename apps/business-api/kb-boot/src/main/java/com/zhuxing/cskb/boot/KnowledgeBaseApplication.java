package com.zhuxing.cskb.boot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(
        scanBasePackages = "com.zhuxing.cskb",
        exclude = {
            org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration.class,
            org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration.class,
            org.springframework.boot.autoconfigure.security.servlet
                    .UserDetailsServiceAutoConfiguration.class,
            org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration.class,
            org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration
                    .class,
            org.springframework.boot.autoconfigure.session.SessionAutoConfiguration.class,
            org.springframework.boot.actuate.autoconfigure.security.servlet
                    .ManagementWebSecurityAutoConfiguration.class,
            org.springframework.boot.actuate.autoconfigure.data.redis
                    .RedisHealthContributorAutoConfiguration.class,
            org.springframework.boot.actuate.autoconfigure.data.redis
                    .RedisReactiveHealthContributorAutoConfiguration.class
        })
public class KnowledgeBaseApplication {
    public static void main(String[] args) {
        String trustStore = System.getenv("CSKB_TLS_TRUSTSTORE");
        if (trustStore != null && !trustStore.isBlank()) {
            String password = System.getenv("CSKB_TRUSTSTORE_PASSWORD");
            if (password == null || password.isBlank())
                throw new IllegalArgumentException("TRUSTSTORE_PASSWORD_REQUIRED");
            System.setProperty("javax.net.ssl.trustStore", trustStore);
            System.setProperty("javax.net.ssl.trustStoreType", "PKCS12");
            System.setProperty("javax.net.ssl.trustStorePassword", password);
        }
        SpringApplication.run(KnowledgeBaseApplication.class, args);
    }
}
