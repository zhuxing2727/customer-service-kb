package com.zhuxing.cskb.boot.bootstrap;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.zhuxing.cskb.common.id.ResourceId;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.TimeZone;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WireConfiguration {
    @Bean
    Jackson2ObjectMapperBuilderCustomizer strictWireFormat() {
        return builder -> {
            builder.timeZone(TimeZone.getTimeZone("UTC"));
            builder.featuresToEnable(
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            builder.featuresToDisable(
                    SerializationFeature.WRITE_DATES_AS_TIMESTAMPS,
                    MapperFeature.ALLOW_COERCION_OF_SCALARS);
            var module = new SimpleModule("cskb-wire-types");
            module.addSerializer(
                    ResourceId.class,
                    new JsonSerializer<>() {
                        public void serialize(
                                ResourceId id, JsonGenerator out, SerializerProvider provider)
                                throws IOException {
                            out.writeString(id.value());
                        }
                    });
            module.addDeserializer(
                    java.time.Instant.class,
                    new JsonDeserializer<>() {
                        public java.time.Instant deserialize(
                                JsonParser input, DeserializationContext context)
                                throws IOException {
                            if (!input.hasToken(JsonToken.VALUE_STRING))
                                throw JsonMappingException.from(input, "INVALID_TIMESTAMP");
                            try {
                                return java.time.Instant.parse(input.getText());
                            } catch (java.time.format.DateTimeParseException error) {
                                throw JsonMappingException.from(input, "INVALID_TIMESTAMP");
                            }
                        }
                    });
            module.addDeserializer(
                    ResourceId.class,
                    new JsonDeserializer<>() {
                        public ResourceId deserialize(
                                JsonParser input, DeserializationContext context)
                                throws IOException {
                            if (!input.hasToken(JsonToken.VALUE_STRING))
                                throw JsonMappingException.from(input, "INVALID_ID");
                            try {
                                return new ResourceId(input.getText());
                            } catch (IllegalArgumentException e) {
                                throw JsonMappingException.from(input, "INVALID_ID");
                            }
                        }
                    });
            module.addSerializer(
                    BigDecimal.class,
                    new JsonSerializer<>() {
                        public void serialize(
                                BigDecimal value, JsonGenerator out, SerializerProvider provider)
                                throws IOException {
                            out.writeString(value.toPlainString());
                        }
                    });
            module.addDeserializer(
                    BigDecimal.class,
                    new JsonDeserializer<>() {
                        public BigDecimal deserialize(
                                JsonParser input, DeserializationContext context)
                                throws IOException {
                            if (!input.hasToken(JsonToken.VALUE_STRING)
                                    || !input.getText()
                                            .matches("-?(0|[1-9][0-9]{0,9})(\\.[0-9]{1,8})?"))
                                throw JsonMappingException.from(input, "INVALID_DECIMAL");
                            return new BigDecimal(input.getText());
                        }
                    });
            builder.modulesToInstall(module);
            builder.postConfigurer(
                    mapper ->
                            mapper.getFactory()
                                    .setStreamReadConstraints(
                                            StreamReadConstraints.builder()
                                                    .maxNestingDepth(32)
                                                    .maxStringLength(65536)
                                                    .maxNumberLength(64)
                                                    .build()));
        };
    }
}
