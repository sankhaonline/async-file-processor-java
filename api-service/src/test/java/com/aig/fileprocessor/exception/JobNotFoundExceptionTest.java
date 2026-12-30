package com.aig.fileprocessor.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JobNotFoundExceptionTest {

    @Test
    void includesTheMissingJobIdInItsMessage() {
        var exception = new JobNotFoundException("job-17");

        assertEquals("Job not found: job-17", exception.getMessage());
    }
}
