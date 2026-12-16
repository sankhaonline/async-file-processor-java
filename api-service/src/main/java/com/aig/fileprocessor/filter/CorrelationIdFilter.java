package com.aig.fileprocessor.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
public class CorrelationIdFilter
        extends OncePerRequestFilter {

    public static final String HEADER =
            "X-Correlation-Id";
    private static final Pattern VALID_CORRELATION_ID =
            Pattern.compile("[A-Za-z0-9._-]{1,128}");

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException,
            IOException {

        String correlationId =
                resolveCorrelationId(request.getHeader(HEADER));

        MDC.put(
                "correlationId",
                correlationId);

        try {
            response.setHeader(HEADER, correlationId);
            filterChain.doFilter(
                    request,
                    response);

        } finally {
            MDC.remove("correlationId");
        }
    }

    static String resolveCorrelationId(String suppliedValue) {
        String candidate = suppliedValue == null
                ? ""
                : suppliedValue.trim();
        return VALID_CORRELATION_ID.matcher(candidate).matches()
                ? candidate
                : UUID.randomUUID().toString();
    }
}