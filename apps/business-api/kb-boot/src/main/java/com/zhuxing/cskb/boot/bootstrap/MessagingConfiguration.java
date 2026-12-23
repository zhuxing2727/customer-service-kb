package com.zhuxing.cskb.boot.bootstrap;

import com.rabbitmq.client.ConnectionFactory;
import com.zhuxing.cskb.platform.infrastructure.messaging.*;
import com.zhuxing.cskb.platform.infrastructure.persistence.TenantWorkDirectory;
import com.zhuxing.cskb.platform.infrastructure.persistence.mapper.OutboxMapper;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "CSKB_BACKEND_ENABLED", havingValue = "true")
public class MessagingConfiguration {
    @Bean
    org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
        scheduler.setPoolSize(3);
        scheduler.setThreadNamePrefix("cskb-maintenance-");
        scheduler.setWaitForTasksToCompleteOnShutdown(false);
        scheduler.setAwaitTerminationSeconds(10);
        return scheduler;
    }

    @Bean
    ConnectionFactory backendRabbitConnectionFactory(Environment env) throws Exception {
        var factory = new ConnectionFactory();
        factory.setHost(env.getRequiredProperty("RABBITMQ_HOST"));
        factory.setPort(env.getProperty("RABBITMQ_PORT", Integer.class, 5672));
        factory.setUsername(env.getRequiredProperty("RABBITMQ_USERNAME"));
        factory.setPassword(env.getRequiredProperty("RABBITMQ_PASSWORD"));
        factory.setVirtualHost(env.getRequiredProperty("RABBITMQ_VHOST"));
        boolean tls = env.getProperty("RABBITMQ_TLS", Boolean.class, false);
        if (java.util.List.of("staging", "production").contains(env.getProperty("APP_ENV", "local"))
                && !tls) throw new IllegalArgumentException("RABBITMQ_TLS_REQUIRED");
        if (tls) {
            factory.useSslProtocol();
            factory.enableHostnameVerification();
        }
        return factory;
    }

    @Bean(destroyMethod = "close")
    RabbitPublisher rabbitPublisher(ConnectionFactory backendRabbitConnectionFactory) {
        return new RabbitPublisher(backendRabbitConnectionFactory);
    }

    @Bean
    OutboxRelay outboxRelay(
            OutboxMapper mapper,
            PlatformTransactionManager transactions,
            RabbitPublisher publisher) {
        return new OutboxRelay(mapper, transactions, publisher::publish);
    }

    @Bean
    TenantWorkDirectory tenantWorkDirectory(DataSource source) {
        return new TenantWorkDirectory(source);
    }
}
