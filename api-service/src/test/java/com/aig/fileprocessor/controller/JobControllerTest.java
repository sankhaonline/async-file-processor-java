package com.aig.fileprocessor.controller;

import com.aig.fileprocessor.dto.JobResponse;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.service.JobService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobControllerTest {

    @Test
    void returnsTheRequestedJobResponse() {
        JobService service = mock(JobService.class);
        JobResponse expected =
                new JobResponse("job-1", JobStatus.DONE, null, null);
        when(service.getJob("job-1")).thenReturn(expected);

        JobResponse actual = new JobController(service).getJob("job-1");

        assertSame(expected, actual);
        verify(service).getJob("job-1");
    }
}
