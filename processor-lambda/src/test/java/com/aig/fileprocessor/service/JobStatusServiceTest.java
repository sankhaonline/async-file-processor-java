package com.aig.fileprocessor.service;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.repository.DynamoJobRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JobStatusServiceTest {

    @Test
    void returnsJobToPendingUntilAttemptLimitIsReached() {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        Job job = jobWithRetryCount(1);
        when(repository.findById("job-1")).thenReturn(Optional.of(job));
        when(repository.update(job)).thenReturn(job);

        JobStatusService service = new JobStatusService(repository);
        service.recordProcessingFailure("job-1", "temporary", 3);

        assertEquals(1, job.getRetryCount());
        assertEquals(JobStatus.PENDING, job.getStatus());

        job.setRetryCount(2);
        job.setStatus(JobStatus.PROCESSING);
        service.recordProcessingFailure("job-1", "temporary", 3);
        assertEquals(2, job.getRetryCount());
        assertEquals(JobStatus.PENDING, job.getStatus());

        job.setRetryCount(3);
        job.setStatus(JobStatus.PROCESSING);
        service.recordProcessingFailure("job-1", "temporary", 3);
        assertEquals(3, job.getRetryCount());
        assertEquals(JobStatus.FAILED, job.getStatus());
    }

    private static Job jobWithRetryCount(int retryCount) {
        Job job = new Job();
        job.setJobId("job-1");
        job.setRetryCount(retryCount);
        job.setStatus(JobStatus.PROCESSING);
        return job;
    }
}
