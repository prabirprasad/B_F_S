package com.blinkut.aiops.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

@Configuration
public class AiOpsConfig {

    @Bean
    Clock clock(AiOpsProperties properties) {
        ZoneId zone = properties.zone() == null || properties.zone().isBlank()
                ? ZoneId.systemDefault()
                : ZoneId.of(properties.zone());
        return Clock.system(zone);
    }
}
