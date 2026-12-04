package com.hospitalmanagement.hospital.config;

import com.hospitalmanagement.hospital.config.openapi.HospitalOpenApiDocumentation;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    public static final String BEARER_AUTH = "bearerAuth";

    @Bean
    public OpenAPI customOpenAPI() {
        return new OpenAPI()
                .components(new Components().addSecuritySchemes(BEARER_AUTH, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                ))
                .info(new Info()
                        .title("Hospital Management API")
                        .version("v1")
                );
    }

    @Bean
    public OpenApiCustomizer hospitalOperationDocumentation() {
        return HospitalOpenApiDocumentation::customize;
    }
}
