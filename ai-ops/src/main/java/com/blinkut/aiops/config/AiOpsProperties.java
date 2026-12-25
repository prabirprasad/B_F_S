package com.blinkut.aiops.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "blinkut.aiops")
public record AiOpsProperties(
        String logDir,
        String prometheusUrl,
        String zone
) {
}
