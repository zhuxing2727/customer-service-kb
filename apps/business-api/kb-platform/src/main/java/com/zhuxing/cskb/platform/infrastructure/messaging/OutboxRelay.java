package com.zhuxing.cskb.platform.infrastructure.messaging;

import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.persistence.entity.OutboxEntity;
import com.zhuxing.cskb.platform.infrastructure.persistence.mapper.OutboxMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class OutboxRelay {
    @FunctionalInterface
    public interface Publisher {
        void publish(String id, String type, String value) throws Exception;
    }

    private record Delivery(OutboxEntity event, String owner) {}

    private final OutboxMapper mapper;
    private final TransactionTemplate tx;
    private final Publisher publisher;

    public OutboxRelay(
            OutboxMapper mapper, PlatformTransactionManager manager, Publisher publisher) {
        this.mapper = mapper;
        this.tx = new TransactionTemplate(manager);
        this.publisher = publisher;
    }

    public int run(ExecutionContext context, int limit) {
        if (limit < 1 || limit > 10) throw new IllegalArgumentException("INVALID_RELAY_BATCH");
        try (var ignored = ExecutionContexts.open(context)) {
            String tenant = context.tenant().tenantId().value();
            List<Delivery> deliveries =
                    tx.execute(
                            status -> {
                                var found = new ArrayList<Delivery>();
                                for (var event : mapper.due(tenant, limit)) {
                                    String owner = UUID.randomUUID().toString();
                                    if (mapper.claim(tenant, event.id(), owner) == 1)
                                        found.add(new Delivery(event, owner));
                                }
                                return found;
                            });
            int sent = 0;
            for (var delivery : deliveries) {
                var event = delivery.event();
                try {
                    publisher.publish(event.eventId(), event.eventType(), event.payloadJson());
                    Integer count =
                            tx.execute(status -> mapper.sent(tenant, event.id(), delivery.owner()));
                    sent += count == null ? 0 : count;
                } catch (Exception ex) {
                    if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
                    int delay = Math.min(300, 5 << Math.min(6, event.attemptCount()));
                    tx.executeWithoutResult(
                            status -> mapper.retry(tenant, event.id(), delivery.owner(), delay));
                }
            }
            return sent;
        }
    }
}
