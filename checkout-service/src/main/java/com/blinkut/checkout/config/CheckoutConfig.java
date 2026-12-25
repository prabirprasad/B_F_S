package com.blinkut.checkout.config;

import com.blinkut.platform.auth.AccessTokenService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class CheckoutConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    AccessTokenService accessTokenService(CheckoutProperties properties, Clock clock) {
        return new AccessTokenService(properties.tokenSecret(), properties.tokenTtlSeconds(), clock);
    }
}
