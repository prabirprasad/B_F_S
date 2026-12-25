package com.blinkut.notify.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI notifyOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Blinkut Notification Worker")
                        .version("0.1.0")
                        .description("Consumes order and inventory events, sends shopper notices, and parks poison messages on notify.dlq.v1."))
                .components(new Components()
                        .addSecuritySchemes("internalAuth", new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name("X-Internal-Token")));
    }
}
