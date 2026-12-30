package com.aig.fileprocessor.service;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.model.FileProcessingResult;
import com.aig.fileprocessor.model.ProcessingClaimResult;
import com.aig.fileprocessor.repository.DynamoJobRepository;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JobStatusServiceTest {

    @Test
    void delegatesClaimResultsToTheRepository() {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        when(repository.claimForProcessing("job-1", 3, 70L))
                .thenReturn(ProcessingClaimResult.CLAIMED);
        JobStatusService service = new JobStatusService(repository);

        assertEquals(
                ProcessingClaimResult.CLAIMED,
                service.claimForProcessing("job-1", 3, 70L));

        when(repository.claimForProcessing("job-2", 3, 70L))
                .thenReturn(ProcessingClaimResult.IN_PROGRESS);
        assertEquals(
                ProcessingClaimResult.IN_PROGRESS,
                service.claimForProcessing("job-2", 3, 70L));
        verify(repository).claimForProcessing("job-1", 3, 70L);
        verify(repository).claimForProcessing("job-2", 3, 70L);
    }

    @Test
    void completesJobAndClearsPriorFailureAndLease() throws Exception {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        Job job = jobWithRetryCount(1);
        job.setErrorMessage("prior failure");
        job.setProcessingLeaseUntilEpochSeconds(100L);
        when(repository.findById("job-1")).thenReturn(Optional.of(job));
        when(repository.update(job)).thenReturn(job);
        JobStatusService service = new JobStatusService(repository);

        service.markDone(
                "job-1",
                new FileProcessingResult("TEXT", Map.of("wordCount", 2L)));

        assertEquals(JobStatus.DONE, job.getStatus());
        assertEquals("TEXT", new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(job.getResultJson()).get("fileType").asText());
        assertNull(job.getErrorMessage());
        assertNull(job.getProcessingLeaseUntilEpochSeconds());
        verify(repository).update(job);
    }

    @Test
    void reportsMissingJobAndTreatsNullRetryCountAsFirstAttempt() {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        when(repository.findById("missing")).thenReturn(Optional.empty());
        Job job = jobWithRetryCount(0);
        job.setRetryCount(null);
        when(repository.findById("job-1")).thenReturn(Optional.of(job));
        when(repository.update(any(Job.class))).thenAnswer(
                invocation -> invocation.getArgument(0));
        JobStatusService service = new JobStatusService(repository);

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getJob("missing"));
        service.recordProcessingFailure("job-1", "temporary", 3);

        assertEquals(JobStatus.PENDING, job.getStatus());
        assertEquals("temporary", job.getErrorMessage());
        assertNull(job.getProcessingLeaseUntilEpochSeconds());
    }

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
