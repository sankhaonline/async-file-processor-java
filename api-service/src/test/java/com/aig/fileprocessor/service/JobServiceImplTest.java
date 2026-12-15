package com.aig.fileprocessor.service;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.repository.JobRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobServiceImplTest {

    @Test
    void marksAnExpiredFinalAttemptAsFailed() {
        JobRepository repository = mock(JobRepository.class);
        Job processing = new Job();
        processing.setJobId("job-1");
        processing.setStatus(JobStatus.PROCESSING);
        processing.setRetryCount(3);
        processing.setProcessingLeaseUntilEpochSeconds(1L);

        Job failed = new Job();
        failed.setJobId("job-1");
        failed.setStatus(JobStatus.FAILED);

        when(repository.findById("job-1"))
                .thenReturn(Optional.of(processing), Optional.of(failed));
        when(repository.failExpiredProcessing(
                eq("job-1"),
                anyLong(),
                eq(3))).thenReturn(true);

        JobServiceImpl service = new JobServiceImpl(repository, 2);
        var response = service.getJob("job-1");

        assertEquals(JobStatus.FAILED, response.status());
        verify(repository).failExpiredProcessing(
                eq("job-1"),
                anyLong(),
                eq(3));
    }
}
