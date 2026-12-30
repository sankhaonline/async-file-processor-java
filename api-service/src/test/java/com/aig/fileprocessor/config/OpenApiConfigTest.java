package com.aig.fileprocessor.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OpenApiConfigTest {

    @Test
    void describesTheFileProcessingApi() {
        var openApi = new OpenApiConfig().fileProcessorOpenApi();

        assertEquals(
                "Asynchronous File Processing API",
                openApi.getInfo().getTitle());
        assertEquals("v1", openApi.getInfo().getVersion());
        assertEquals("AIG", openApi.getInfo().getContact().getName());
        assertEquals(
                "engineering@aig.com",
                openApi.getInfo().getContact().getEmail());
        assertEquals("MIT License", openApi.getInfo().getLicense().getName());
        assertEquals("bearer",
                openApi.getComponents().getSecuritySchemes().get("bearerAuth").getScheme());
        assertEquals(1, openApi.getSecurity().size());
    }
}
