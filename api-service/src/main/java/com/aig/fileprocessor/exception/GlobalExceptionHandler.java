package com.aig.fileprocessor.exception;

import com.aig.fileprocessor.dto.ErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(JobNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ErrorResponse handleNotFound(
            JobNotFoundException ex) {

        return new ErrorResponse(
                Instant.now(),
                404,
                ex.getMessage()
        );
    }

    @ExceptionHandler(NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ErrorResponse handleResourceNotFound(
            NoResourceFoundException ex) {

        return new ErrorResponse(
                Instant.now(),
                404,
                "Resource not found"
        );
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleBadRequest(
            IllegalArgumentException ex) {

        return new ErrorResponse(
                Instant.now(),
                400,
                ex.getMessage()
        );
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErrorResponse> handleStatusException(
            ResponseStatusException ex) {

        int status = ex.getStatusCode().value();
        return ResponseEntity
                .status(ex.getStatusCode())
                .body(new ErrorResponse(
                        Instant.now(),
                        status,
                        ex.getReason() == null
                                ? "Request could not be completed"
                                : ex.getReason()));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleMissingParameter(
            MissingServletRequestParameterException ex) {

        return new ErrorResponse(
                Instant.now(),
                400,
                "Missing required parameter: " + ex.getParameterName()
        );
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    @ResponseStatus(HttpStatus.CONTENT_TOO_LARGE)
    public ErrorResponse handleUploadTooLarge(
            MaxUploadSizeExceededException ex) {

        return new ErrorResponse(
                Instant.now(),
                413,
                "File exceeds the maximum upload size"
        );
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public ErrorResponse handleGeneral(
            Exception ex) {

        LOGGER.error("Unhandled request exception", ex);
        return new ErrorResponse(
                Instant.now(),
                500,
                "An unexpected error occurred"
        );
    }
}