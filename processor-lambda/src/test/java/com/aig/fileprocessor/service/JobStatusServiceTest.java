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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JobStatusServiceTest {

    @Test
    void delegatesClaimResultsToTheRepository() {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        when(repository.claimForProcessing("job-1", 3, 70L, "token"))
                .thenReturn(ProcessingClaimResult.CLAIMED);
        JobStatusService service = new JobStatusService(repository);

        assertEquals(
                ProcessingClaimResult.CLAIMED,
                service.claimForProcessing("job-1", 3, 70L, "token"));

        when(repository.claimForProcessing("job-2", 3, 70L, "token"))
                .thenReturn(ProcessingClaimResult.IN_PROGRESS);
        assertEquals(
                ProcessingClaimResult.IN_PROGRESS,
                service.claimForProcessing("job-2", 3, 70L, "token"));
        verify(repository).claimForProcessing("job-1", 3, 70L, "token");
        verify(repository).claimForProcessing("job-2", 3, 70L, "token");
    }

    @Test
    void completesJobAndClearsPriorFailureAndLease() throws Exception {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        JobStatusService service = new JobStatusService(repository);

        service.markDone(
                "job-1",
                new FileProcessingResult("TEXT", Map.of("wordCount", 2L)),
                "token");

        var result = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(repository).completeProcessing(
                org.mockito.ArgumentMatchers.eq("job-1"),
                org.mockito.ArgumentMatchers.eq("token"),
                result.capture());
        assertEquals("TEXT", new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(result.getValue()).get("fileType").asText());
    }

    @Test
    void reportsMissingJobAndTreatsNullRetryCountAsFirstAttempt() {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        when(repository.findById("missing")).thenReturn(Optional.empty());
        Job job = jobWithRetryCount(0);
        job.setRetryCount(null);
        when(repository.findById("job-1")).thenReturn(Optional.of(job));
        JobStatusService service = new JobStatusService(repository);

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getJob("missing"));
        service.recordProcessingFailure("job-1", "temporary", 3, "token");
        verify(repository).failProcessing("job-1", "token", JobStatus.PENDING, "temporary");
    }

    @Test
    void returnsJobToPendingUntilAttemptLimitIsReached() {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        Job job = jobWithRetryCount(1);
        when(repository.findById("job-1")).thenReturn(Optional.of(job));
        JobStatusService service = new JobStatusService(repository);
        service.recordProcessingFailure("job-1", "temporary", 3, "token");

        assertEquals(1, job.getRetryCount());
        verify(repository).failProcessing("job-1", "token", JobStatus.PENDING, "temporary");

        job.setRetryCount(2);
        job.setStatus(JobStatus.PROCESSING);
        service.recordProcessingFailure("job-1", "temporary", 3, "token");
        assertEquals(2, job.getRetryCount());

        job.setRetryCount(3);
        job.setStatus(JobStatus.PROCESSING);
        service.recordProcessingFailure("job-1", "temporary", 3, "token");
        assertEquals(3, job.getRetryCount());
        verify(repository).failProcessing("job-1", "token", JobStatus.FAILED, "temporary");
    }

    private static Job jobWithRetryCount(int retryCount) {
        Job job = new Job();
        job.setJobId("job-1");
        job.setRetryCount(retryCount);
        job.setStatus(JobStatus.PROCESSING);
        return job;
    }
}
