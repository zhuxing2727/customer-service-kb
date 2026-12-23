package com.zhuxing.cskb.boot.bootstrap;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.zhuxing.cskb.common.id.IdGenerator;
import com.zhuxing.cskb.platform.api.CursorCodec;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.id.NodeLease;
import com.zhuxing.cskb.platform.infrastructure.id.SnowflakeIdGenerator;
import com.zhuxing.cskb.platform.infrastructure.pagination.HmacCursorCodec;
import com.zhuxing.cskb.platform.infrastructure.tenant.TenantSqlPlugins;
import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class RuntimeConfiguration {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    RuntimeSettings runtimeSettings(Environment environment) {
        return RuntimeSettings.load(environment);
    }

    @Bean(destroyMethod = "close")
    NodeLease nodeLease(RuntimeSettings settings) {
        return new NodeLease(settings.nodeDirectory(), settings.node());
    }

    @Bean
    IdGenerator idGenerator(Clock clock, RuntimeSettings settings, NodeLease lease) {
        return new SnowflakeIdGenerator(clock, settings.node(), lease::reserve);
    }

    @Bean
    CursorCodec cursorCodec(Clock clock, RuntimeSettings settings) {
        return new HmacCursorCodec(settings.cursorKey(), clock, Duration.ofMinutes(15));
    }

    @Bean
    TaskDecorator contextTaskDecorator() {
        return ExecutionContexts::capture;
    }

    @Bean(name = "applicationTaskExecutor")
    ThreadPoolTaskExecutor applicationTaskExecutor(
            TaskDecorator contextTaskDecorator, Environment environment) {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(
                environment.getProperty("spring.task.execution.pool.core-size", Integer.class, 4));
        executor.setMaxPoolSize(
                environment.getProperty("spring.task.execution.pool.max-size", Integer.class, 16));
        executor.setQueueCapacity(
                environment.getProperty(
                        "spring.task.execution.pool.queue-capacity", Integer.class, 100));
        executor.setThreadNamePrefix("cskb-application-");
        executor.setTaskDecorator(contextTaskDecorator);
        return executor;
    }

    @Bean
    MybatisPlusInterceptor mybatisPlusInterceptor() {
        return TenantSqlPlugins.create();
    }
}
