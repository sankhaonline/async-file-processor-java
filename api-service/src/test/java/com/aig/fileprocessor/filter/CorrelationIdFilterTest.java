package com.aig.fileprocessor.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
        assertGeneratedUuid(CorrelationIdFilter.resolveCorrelationId(null));
        assertGeneratedUuid(CorrelationIdFilter.resolveCorrelationId("  "));
    }

    @Test
    void addsCorrelationHeaderAndClearsMdcAfterTheRequest() throws Exception {
        var request = mock(HttpServletRequest.class);
        var response = mock(HttpServletResponse.class);
        var chain = mock(FilterChain.class);
        when(request.getHeader(CorrelationIdFilter.HEADER))
                .thenReturn("request-42");
        doAnswer(invocation -> {
            assertEquals("request-42", MDC.get("correlationId"));
            return null;
        }).when(chain).doFilter(request, response);

        new CorrelationIdFilter().doFilterInternal(request, response, chain);

        verify(response).setHeader(CorrelationIdFilter.HEADER, "request-42");
        verify(chain).doFilter(request, response);
        assertNull(MDC.get("correlationId"));
    }

    @Test
    void clearsMdcWhenTheFilterChainThrows() throws Exception {
        var request = mock(HttpServletRequest.class);
        var response = mock(HttpServletResponse.class);
        var chain = mock(FilterChain.class);
        when(request.getHeader(CorrelationIdFilter.HEADER))
                .thenReturn("request-43");
        doAnswer(invocation -> {
            throw new ServletException("downstream failure");
        }).when(chain).doFilter(any(), any());

        assertThrows(
                ServletException.class,
                () -> new CorrelationIdFilter()
                        .doFilterInternal(request, response, chain));

        assertNull(MDC.get("correlationId"));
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
