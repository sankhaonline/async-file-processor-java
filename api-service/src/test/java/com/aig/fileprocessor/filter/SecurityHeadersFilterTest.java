package com.aig.fileprocessor.filter;

import org.junit.jupiter.api.Test;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class SecurityHeadersFilterTest {

    @Test
    void addsBaselineSecurityHeaders() throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);

        new SecurityHeadersFilter().doFilter(
                mock(HttpServletRequest.class),
                response,
                mock(FilterChain.class));

        verify(response).setHeader("Strict-Transport-Security", "max-age=31536000");
        verify(response).setHeader("X-Content-Type-Options", "nosniff");
        verify(response).setHeader("X-Frame-Options", "DENY");
        verify(response).setHeader(
                "Content-Security-Policy",
                "frame-ancestors 'none'");
    }
}
