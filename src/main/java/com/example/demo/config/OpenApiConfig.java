package com.example.demo.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;


@Configuration
public class OpenApiConfig {
    @Bean
    public OpenAPI yakartaOpenAPI() {
        return new OpenAPI().info(new Info()
            .title("LEVEL-UP GAMER API REST")
            .description("API de LEVEL-UP GAMER: catálogo de juegos, categorías, usuarios y pedidos. "
                + "Permite consultar, crear, modificar y eliminar registros.")
            .version("1.0.0")
            .contact(new Contact()
                .name("Equipo LEVEL-UP GAMER")
                .email("Mcyakartalovin@solab.cl")));
    }
}
