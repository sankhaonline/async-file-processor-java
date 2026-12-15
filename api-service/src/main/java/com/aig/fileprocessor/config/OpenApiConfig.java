package com.aig.fileprocessor.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI fileProcessorOpenApi() {

        return new OpenAPI()
                .info(new Info()
                        .title("Asynchronous File Processing API")
                        .description("""
                                REST API for uploading files, tracking
                                asynchronous processing jobs, and retrieving
                                processing results.
                                """)
                        .version("v1")
                        .contact(new Contact()
                                .name("AIG")
                                .email("engineering@aig.com"))
                        .license(new License()
                                .name("MIT License")));
    }
}