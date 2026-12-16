package com.aig.fileprocessor.filter;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CorrelationIdFilterTest {

    @Test
    void preservesTrimmedSafeCorrelationIds() {
        assertEquals(
                "upstream.request-17",
                CorrelationIdFilter.resolveCorrelationId(
                        " upstream.request-17 "));
    }

    @Test
    void replacesInvalidOrOversizedCorrelationIds() {
        assertGeneratedUuid(
                CorrelationIdFilter.resolveCorrelationId("bad\r\nheader"));
        assertGeneratedUuid(
                CorrelationIdFilter.resolveCorrelationId("x".repeat(129)));
    }

    private static void assertGeneratedUuid(String correlationId) {
        assertNotEquals("bad\r\nheader", correlationId);
        assertTrue(isUuid(correlationId));
    }

    private static boolean isUuid(String value) {
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }
}
