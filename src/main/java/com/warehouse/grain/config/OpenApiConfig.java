package com.warehouse.grain.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    private static final String SECURITY_SCHEME = "bearerAuth";

    @Bean
    public OpenAPI grainOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Warehouse Grain Management System API")
                        .version("1.0.0")
                        .description("""
                                Lot-level grain inventory: intake, storage, condition monitoring
                                (moisture and temperature), quality grading, spoilage risk scoring,
                                and FIFO/FEFO dispatch allocation.""")
                        .contact(new Contact().name("Warehouse Operations")))
                .addSecurityItem(new SecurityRequirement().addList(SECURITY_SCHEME))
                .components(new Components().addSecuritySchemes(SECURITY_SCHEME,
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Access token from POST /api/auth/login")));
    }
}
