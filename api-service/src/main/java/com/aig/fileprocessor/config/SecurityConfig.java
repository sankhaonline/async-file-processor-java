package com.aig.fileprocessor.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(OidcProperties.class)
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) {
        http.authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/actuator/health").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer ->
                        resourceServer.jwt(Customizer.withDefaults()))
                .cors(Customizer.withDefaults())
                .csrf(csrf -> csrf.disable());
        return http.build();
    }

    @Bean
    JwtDecoder jwtDecoder(OidcProperties properties) {
        String jwksUri = normalize(properties.jwksUri());
        String issuer = normalize(properties.issuerUri());
        NimbusJwtDecoder decoder;
        if (jwksUri != null) {
            decoder = NimbusJwtDecoder.withJwkSetUri(jwksUri).build();
        } else if (issuer != null) {
            decoder = NimbusJwtDecoder.withIssuerLocation(issuer).build();
        } else {
            throw new IllegalStateException("Configure app.oidc.jwks-uri or app.oidc.issuer-uri");
        }

        OAuth2TokenValidator<Jwt> validator = issuer == null
                ? jwt -> OAuth2TokenValidatorResult.success()
                : JwtValidators.createDefaultWithIssuer(issuer);
        String audience = normalize(properties.audience());
        if (audience != null) {
            OAuth2TokenValidator<Jwt> audienceValidator = jwt ->
                    jwt.getAudience().contains(audience)
                            ? OAuth2TokenValidatorResult.success()
                            : OAuth2TokenValidatorResult.failure(new OAuth2Error(
                                    "invalid_token", "JWT audience does not include " + audience, null));
            validator = new DelegatingOAuth2TokenValidator<>(validator, audienceValidator);
        }
        decoder.setJwtValidator(validator);
        return decoder;
    }

    static String normalize(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
