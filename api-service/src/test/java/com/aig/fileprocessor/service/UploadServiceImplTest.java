package com.aig.fileprocessor.service;

import com.aig.fileprocessor.repository.JobRepository;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.validation.FileValidator;
import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadResponse;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UploadServiceImplTest {

    @Test
    void recordsAuthenticatedOwnerOnDirectUploads()
            throws ReflectiveOperationException, IOException {
        JobRepository repository = mock(JobRepository.class);
        when(repository.finishUploadReservation(any(), anyLong())).thenReturn(true);
        S3Client s3 = mock(S3Client.class);
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());
        MultipartFile file = mock(MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn("sample.txt");
        when(file.getSize()).thenReturn(3L);
        when(file.getBytes()).thenReturn(new byte[] {1, 2, 3});
        UploadServiceImpl service = new UploadServiceImpl(s3, repository, mock(FileValidator.class));
        setField(service, "bucketName", "bucket");
        service.upload(file, null, "owner-a");

        var captor = org.mockito.ArgumentCaptor.forClass(Job.class);
        verify(repository).save(captor.capture());
        assertEquals("owner-a", captor.getValue().getOwnerId());
    }

    @Test
    void createsMultipartReservationForLargeFiles()
            throws ReflectiveOperationException {
        JobRepository repository = mock(JobRepository.class);
        S3Client s3 = mock(S3Client.class);
        when(s3.createMultipartUpload(any(CreateMultipartUploadRequest.class)))
                .thenReturn(CreateMultipartUploadResponse.builder().uploadId("upload-1").build());
        UploadServiceImpl service = new UploadServiceImpl(
                s3, mock(S3Presigner.class), repository, mock(FileValidator.class));
        setField(service, "bucketName", "bucket");
        setField(service, "multipartPartSizeBytes", 10L * 1024 * 1024);

        var response = service.createMultipartUpload(
                new com.aig.fileprocessor.dto.MultipartUploadRequest(
                        "large.csv", "text/csv", 1_073_741_824L),
                null,
                "owner-a");

        assertEquals(10 * 1024 * 1024L, response.partSizeBytes());
        assertEquals(103, response.partCount());
        var captor = org.mockito.ArgumentCaptor.forClass(Job.class);
        verify(repository).update(captor.capture());
        assertEquals("owner-a", captor.getValue().getOwnerId());
        assertEquals("upload-1", captor.getValue().getMultipartUploadId());
        assertEquals(1_073_741_824L, captor.getValue().getFileSizeBytes());
    }

    @Test
    void multipartOperationsDoNotUseAnotherOwnersJob() {
        JobRepository repository = mock(JobRepository.class);
        S3Client s3 = mock(S3Client.class);
        when(repository.findByIdAndOwner("job", "owner-b")).thenReturn(Optional.empty());
        UploadServiceImpl service = new UploadServiceImpl(
                s3, mock(S3Presigner.class), repository, mock(FileValidator.class));

        assertThrows(com.aig.fileprocessor.exception.JobNotFoundException.class,
                () -> service.presignMultipartPart("job", 1, "owner-b"));
        verifyNoInteractions(s3);
    }

    @Test
    void rejectsOversizedIdempotencyKeys() {
        var service = new UploadServiceImpl(
                mock(S3Client.class),
                mock(JobRepository.class),
                mock(FileValidator.class));
        MultipartFile file = mock(MultipartFile.class);

        assertThrows(
                IllegalArgumentException.class,
                () -> service.upload(file, "x".repeat(201)));
    }

    @Test
    void rejectsRetryingAnIdempotencyKeyWhoseJobAlreadyFailed() {
        JobRepository repository = mock(JobRepository.class);
        Job failedJob = new Job();
        failedJob.setJobId("job-failed");
        failedJob.setStatus(JobStatus.FAILED);
        when(repository.saveIfIdempotencyKeyAvailable(any()))
                .thenReturn(Optional.of(failedJob));
        MultipartFile file = mock(MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn("sample.txt");
        when(file.getSize()).thenReturn(6L);
        UploadServiceImpl service = new UploadServiceImpl(
                mock(S3Client.class),
                repository,
                mock(FileValidator.class));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.upload(file, "upload-key"));

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
    }

    @Test
    void reconcilesExpiredDuplicateBeforeReportingConflict() {
        JobRepository repository = mock(JobRepository.class);
        Job pending = Job.create("existing", "sample.txt", "corr", "key", 6);
        pending.setUploadReservationUntilEpochSeconds(1L);
        Job failed = new Job();
        failed.setStatus(JobStatus.FAILED);
        when(repository.saveIfIdempotencyKeyAvailable(any())).thenReturn(Optional.of(pending));
        when(repository.findById("existing")).thenReturn(Optional.of(failed));
        S3Client s3 = mock(S3Client.class);
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(404).build());
        MultipartFile file = mock(MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn("sample.txt");
        var service = new UploadServiceImpl(s3, repository, mock(FileValidator.class));

        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> service.upload(file, "key")).getStatusCode());
        verify(repository).resolveExpiredUpload("existing", 1, true, 0);
    }

    @Test
    void asksConcurrentDuplicateToRetry() {
        JobRepository repository = mock(JobRepository.class);
        Job existing = Job.create("existing", "sample.txt", "corr", "key", 6);
        existing.setUploadReservationUntilEpochSeconds(Instant.now().getEpochSecond() + 60);
        when(repository.saveIfIdempotencyKeyAvailable(any())).thenReturn(Optional.of(existing));
        MultipartFile file = mock(MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn("sample.txt");
        S3Client s3 = mock(S3Client.class);
        var service = new UploadServiceImpl(s3, repository, mock(FileValidator.class));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.upload(file, "key"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
        verify(s3, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void doesNotReportSuccessAfterReservationExpired() throws IOException, ReflectiveOperationException {
        S3Client s3 = mock(S3Client.class);
        JobRepository repository = mock(JobRepository.class);
        Job failed = new Job();
        failed.setStatus(JobStatus.FAILED);
        when(repository.findById(any())).thenReturn(Optional.of(failed));
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().versionId("version").build());
        MultipartFile file = mock(MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn("sample.txt");
        when(file.getBytes()).thenReturn(new byte[] {1});
        var service = new UploadServiceImpl(s3, repository, mock(FileValidator.class));
        setField(service, "bucketName", "bucket");

        assertThrows(RuntimeException.class, () -> service.upload(file, null));
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void restoresInterruptStatusWhenLocalEventPublishingIsInterrupted()
            throws IOException, ReflectiveOperationException {
        S3Client s3Client = mock(S3Client.class);
        JobRepository repository = mock(JobRepository.class);
        MultipartFile file = mock(MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn("sample.txt");
        when(file.getSize()).thenReturn(6L);
        when(file.getBytes()).thenReturn(new byte[] {1, 2, 3});
        when(file.getContentType()).thenReturn("text/plain");
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().versionId("version-1").build());

        UploadServiceImpl service = new UploadServiceImpl(
                s3Client,
                repository,
                mock(FileValidator.class));
        setField(service, "bucketName", "test-bucket");
        setField(
                service,
                "localProcessingEndpoint",
                "http://localhost:9001/events");

        Thread.currentThread().interrupt();
        try {
            RuntimeException exception = assertThrows(
                    RuntimeException.class,
                    () -> service.upload(file, null));

            assertEquals(InterruptedException.class, exception.getCause().getClass());
            assertTrue(Thread.currentThread().isInterrupted());
            verify(repository).failUnprocessedUpload(any(), any());
            verify(s3Client, never()).deleteObject(any(DeleteObjectRequest.class));
        } finally {
            Thread.interrupted();
        }
    }

    private static void setField(Object target, String fieldName, Object value)
            throws ReflectiveOperationException {
        var field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
