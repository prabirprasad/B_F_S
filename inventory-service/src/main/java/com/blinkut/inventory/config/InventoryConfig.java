package com.blinkut.inventory.config;

import com.blinkut.platform.auth.AccessTokenService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class InventoryConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    AccessTokenService accessTokenService(InventoryProperties properties, Clock clock) {
        return new AccessTokenService(properties.tokenSecret(), properties.tokenTtlSeconds(), clock);
    }
}
