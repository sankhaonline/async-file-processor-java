package com.aig.fileprocessor.service;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.exception.JobNotFoundException;
import com.aig.fileprocessor.repository.JobRepository;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobServiceImplTest {

    @Test
    void hidesJobsOwnedByAnotherSubject() {
        JobRepository repository = mock(JobRepository.class);
        when(repository.findByIdAndOwner("job", "owner-b")).thenReturn(Optional.empty());

        assertThrows(JobNotFoundException.class,
                () -> new JobServiceImpl(repository, 2, mock(S3Client.class), "bucket", "")
                        .getJob("job", "owner-b"));
        verify(repository, never()).findById("job");
    }

    @Test
    void reconcilesExpiredUploadDuringStatusLookup() {
        JobRepository repository = mock(JobRepository.class);
        S3Client s3 = mock(S3Client.class);
        Job reserved = Job.create("job", "input.txt", "corr", "key", 1);
        reserved.setUploadReservationUntilEpochSeconds(1L);
        Job failed = new Job();
        failed.setJobId("job");
        failed.setStatus(JobStatus.FAILED);
        when(repository.findById("job")).thenReturn(Optional.of(reserved), Optional.of(failed));
        when(s3.headObject(org.mockito.ArgumentMatchers.any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(404).build());

        assertEquals(JobStatus.FAILED,
                new JobServiceImpl(repository, 2, s3, "bucket", "").getJob("job").status());
        verify(repository).resolveExpiredUpload("job", 1, true, 0);
    }

    @Test
    void returnsStoredResultAndErrorForACompletedJob() {
        JobRepository repository = mock(JobRepository.class);
        Job done = new Job();
        done.setJobId("job-done");
        done.setStatus(JobStatus.DONE);
        done.setResultJson("{\"count\":4}");
        when(repository.findById("job-done")).thenReturn(Optional.of(done));

        var response = new JobServiceImpl(repository, 2, mock(S3Client.class), "bucket", "").getJob("job-done");

        assertEquals(JobStatus.DONE, response.status());
        assertEquals(4, response.result().get("count").asInt());
        verify(repository, never()).failExpiredProcessing(
                eq("job-done"),
                anyLong(),
                eq(3));
    }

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

        JobServiceImpl service = new JobServiceImpl(repository, 2, mock(S3Client.class), "bucket", "");
        var response = service.getJob("job-1");

        assertEquals(JobStatus.FAILED, response.status());
        verify(repository).failExpiredProcessing(
                eq("job-1"),
                anyLong(),
                eq(3));
    }

    @Test
    void leavesActiveFinalAttemptAloneAndRejectsMissingOrInvalidJobs() {
        JobRepository repository = mock(JobRepository.class);
        Job processing = new Job();
        processing.setJobId("active-job");
        processing.setStatus(JobStatus.PROCESSING);
        processing.setRetryCount(3);
        processing.setProcessingLeaseUntilEpochSeconds(
                Instant.now().getEpochSecond() + 60);
        Job invalid = new Job();
        invalid.setJobId("invalid-job");
        invalid.setStatus(JobStatus.DONE);
        invalid.setResultJson("{bad-json");
        when(repository.findById("active-job"))
                .thenReturn(Optional.of(processing));
        when(repository.findById("missing"))
                .thenReturn(Optional.empty());
        when(repository.findById("invalid"))
                .thenReturn(Optional.of(invalid));
        JobServiceImpl service = new JobServiceImpl(repository, 2, mock(S3Client.class), "bucket", "");

        assertEquals(
                JobStatus.PROCESSING,
                service.getJob("active-job").status());
        verify(repository, never()).failExpiredProcessing(
                eq("active-job"),
                anyLong(),
                eq(3));
        assertThrows(
                JobNotFoundException.class,
                () -> service.getJob("missing"));
        assertThrows(
                RuntimeException.class,
                () -> service.getJob("invalid"));
    }
}
