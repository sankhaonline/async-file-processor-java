package com.aig.fileprocessor.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalExceptionHandlerTest {

    @Test
    void mapsMissingJobsAndInvalidRequests() {
        var handler = new GlobalExceptionHandler();

        var missingJob = handler.handleNotFound(
                new JobNotFoundException("job-2"));
        var invalidRequest = handler.handleBadRequest(
                new IllegalArgumentException("bad input"));
        var missingParameter = handler.handleMissingParameter(
                new MissingServletRequestParameterException(
                        "file",
                        "MultipartFile"));

        assertEquals(404, missingJob.status());
        assertEquals("Job not found: job-2", missingJob.message());
        assertEquals(400, invalidRequest.status());
        assertEquals("bad input", invalidRequest.message());
        assertEquals(400, missingParameter.status());
        assertEquals(
                "Missing required parameter: file",
                missingParameter.message());
    }

    @Test
    void mapsOversizedUploadsAndUnexpectedErrorsToSafeResponses() {
        var handler = new GlobalExceptionHandler();

        var oversized = handler.handleUploadTooLarge(
                new MaxUploadSizeExceededException(1024L));
        var unexpected = handler.handleGeneral(
                new IllegalStateException("private implementation detail"));

        assertEquals(413, oversized.status());
        assertEquals(
                "File exceeds the maximum upload size",
                oversized.message());
        assertEquals(500, unexpected.status());
        assertEquals(
                "An unexpected error occurred",
                unexpected.message());
    }

    @Test
    void mapsMissingResourcesToNotFound() {
        var exception = new NoResourceFoundException(
                HttpMethod.GET,
                "/api-docs",
                "/api-docs");

        var response = new GlobalExceptionHandler()
                .handleResourceNotFound(exception);

        assertEquals(404, response.status());
        assertEquals("Resource not found", response.message());
    }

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

    @Test
    void usesFallbackMessageWhenStatusExceptionHasNoReason() {
        var response = new GlobalExceptionHandler()
                .handleStatusException(
                        new ResponseStatusException(HttpStatus.BAD_REQUEST));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(
                "Request could not be completed",
                response.getBody().message());
    }
}
