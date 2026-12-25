package com.blinkut.aiops.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI aiOpsOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Blinkut AI Ops API")
                        .version("0.1.0")
                        .description("Read-only copilot over JSON logs and Prometheus metrics. Not on the reserve path."));
    }
}
