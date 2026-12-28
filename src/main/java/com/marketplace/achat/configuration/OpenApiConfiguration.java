package com.marketplace.achat.configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfiguration {

    @Bean
    public OpenAPI achatOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("E-Marketplace — Achat Microservice API")
                        .version("1.0.0")
                        .description("""
                                Customer purchase bounded context (Cart, Guest & Registered Checkout Saga, \
                                Immutable Order Snapshots, Pre-Fulfilment Cancellation & Compensation, \
                                Transactional Outbox & Admin Workflow Reconciliation).
                                """)
                        .contact(new Contact().name("Achat Engineering Team")))
                .components(new Components()
                        .addSecuritySchemes("bearerAuth", new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("JWT Bearer token for registered customers (ROLE_CUSTOMER) or operators (ROLE_ADMIN)"))
                        .addSecuritySchemes("guestAccessToken", new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name("X-Guest-Access-Token")
                                .description("Cryptographically random expiring guest order access token returned once at guest checkout"))
                        .addSecuritySchemes("guestSessionId", new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name("X-Guest-Session-Id")
                                .description("Guest cart session token returned on guest cart creation")));
    }
}
