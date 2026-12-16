package com.aig.fileprocessor.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalExceptionHandlerTest {

    @Test
    void preservesConflictStatusAndMessageForUploadRetry() {
        var exception = new ResponseStatusException(
                HttpStatus.CONFLICT,
                "This idempotency key belongs to a failed upload.");

        var response = new GlobalExceptionHandler()
                .handleStatusException(exception);

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals(
                "This idempotency key belongs to a failed upload.",
                response.getBody().message());
    }
}
