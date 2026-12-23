package com.zhuxing.cskb.boot.bootstrap;

import com.zhuxing.cskb.platform.api.ObjectStorage;
import com.zhuxing.cskb.platform.infrastructure.storage.S3ObjectStorage;
import com.zhuxing.cskb.platform.infrastructure.storage.S3Signer;
import java.net.URI;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration
@ConditionalOnProperty(name = "CSKB_BACKEND_ENABLED", havingValue = "true")
public class ObjectStorageConfiguration {
    @Bean
    ObjectStorage objectStorage(Environment env, Clock clock) {
        URI endpoint = URI.create(env.getRequiredProperty("S3_ENDPOINT_URL"));
        if (java.util.List.of("production", "staging").contains(env.getProperty("APP_ENV", "local"))
                && !endpoint.getScheme().equals("https"))
            throw new IllegalArgumentException("OBJECT_STORAGE_TLS_REQUIRED");
        URI publicEndpoint =
                URI.create(env.getProperty("S3_PUBLIC_ENDPOINT_URL", endpoint.toString()));
        if (java.util.List.of("production", "staging").contains(env.getProperty("APP_ENV", "local"))
                && !publicEndpoint.getScheme().equals("https"))
            throw new IllegalArgumentException("OBJECT_STORAGE_TLS_REQUIRED");
        return new S3ObjectStorage(
                new S3Signer(
                        endpoint,
                        env.getRequiredProperty("S3_BUCKET"),
                        env.getProperty("S3_REGION", "us-east-1"),
                        env.getRequiredProperty("S3_ACCESS_KEY_ID"),
                        env.getRequiredProperty("S3_SECRET_ACCESS_KEY"),
                        clock),
                new S3Signer(
                        publicEndpoint,
                        env.getRequiredProperty("S3_BUCKET"),
                        env.getProperty("S3_REGION", "us-east-1"),
                        env.getRequiredProperty("S3_ACCESS_KEY_ID"),
                        env.getRequiredProperty("S3_SECRET_ACCESS_KEY"),
                        clock));
    }
}
