package com.zhuxing.cskb.boot.bootstrap;

import com.zhuxing.cskb.boot.telemetry.MicrometerConversationTelemetry;
import com.zhuxing.cskb.conversation.application.gateway.ConversationTelemetry;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
public class BackendConversationTelemetryConfiguration {
    @Bean
    ConversationTelemetry conversationTelemetry(MeterRegistry registry, Environment environment) {
        return new MicrometerConversationTelemetry(
                registry, environment.getProperty("APP_ENV", "local"));
    }
}
