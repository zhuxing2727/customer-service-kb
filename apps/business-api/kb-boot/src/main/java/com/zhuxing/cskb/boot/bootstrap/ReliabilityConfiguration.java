package com.zhuxing.cskb.boot.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.platform.api.*;
import com.zhuxing.cskb.platform.infrastructure.idempotency.ReplayPolicy;
import com.zhuxing.cskb.platform.infrastructure.persistence.mapper.*;
import com.zhuxing.cskb.platform.infrastructure.persistence.repository.*;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
@ConditionalOnProperty(name = "CSKB_AUTH_ENABLED", havingValue = "true")
public class ReliabilityConfiguration {
    @Bean
    IdempotencyExecutor idempotencyExecutor(
            IdempotencyMapper mapper,
            IdGenerator ids,
            PlatformTransactionManager transactions,
            ObjectMapper json) {
        return new MybatisIdempotencyExecutor(mapper, ids, transactions, json, new ReplayPolicy());
    }

    @Bean
    OutboxStore outboxStore(OutboxMapper mapper, IdGenerator ids, ObjectMapper json, Clock clock) {
        return new MybatisOutboxStore(mapper, ids, json, clock);
    }

    @Bean
    InboxStore inboxStore(
            InboxMapper mapper,
            IdGenerator ids,
            ObjectMapper json,
            PlatformTransactionManager transactions) {
        return new MybatisInboxStore(mapper, ids, json, transactions);
    }
}
