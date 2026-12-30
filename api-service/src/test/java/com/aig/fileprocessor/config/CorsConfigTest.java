package com.aig.fileprocessor.config;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CorsConfigTest {

    @Test
    void registersCorsPolicyForConfiguredFrontendOrigin() throws Exception {
        CorsConfig config = new CorsConfig();
        Field allowedOrigin =
                CorsConfig.class.getDeclaredField("allowedOrigin");
        allowedOrigin.setAccessible(true);
        allowedOrigin.set(config, "https://ui.example.test");
        ExposedCorsRegistry registry = new ExposedCorsRegistry();

        config.addCorsMappings(registry);

        var cors = registry.configurations().get("/**");
        assertEquals(
                java.util.List.of("https://ui.example.test"),
                cors.getAllowedOrigins());
        assertEquals(
                java.util.List.of("GET", "POST", "DELETE", "OPTIONS"),
                cors.getAllowedMethods());
        assertEquals(
                java.util.List.of(
                        "Content-Type",
                        "X-Idempotency-Key",
                        "X-Correlation-Id",
                        "Authorization"),
                cors.getAllowedHeaders());
        assertEquals(
                java.util.List.of("X-Correlation-Id"),
                cors.getExposedHeaders());
        assertEquals(3600L, cors.getMaxAge());
    }

    private static final class ExposedCorsRegistry extends CorsRegistry {
        private java.util.Map<String, org.springframework.web.cors.CorsConfiguration>
        configurations() {
            return getCorsConfigurations();
        }
    }
}
