package com.aig.fileprocessor.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.oidc")
public record OidcProperties(
        String issuerUri,
        String jwksUri,
        String audience) {
}
