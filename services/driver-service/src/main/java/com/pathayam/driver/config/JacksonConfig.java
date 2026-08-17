package com.pathayam.driver.config;

import com.pathayam.driver.util.InstantMillisSerializer;
import com.pathayam.driver.util.MoneySerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;
import java.time.Instant;

@Configuration
public class JacksonConfig {

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer pathayamJacksonCustomizer() {
        return builder -> builder
                .serializerByType(BigDecimal.class, new MoneySerializer())
                .serializerByType(Instant.class, new InstantMillisSerializer());
    }
}
