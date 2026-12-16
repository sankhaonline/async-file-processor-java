package com.aig.fileprocessor.service;

import com.aig.fileprocessor.repository.JobRepository;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.validation.FileValidator;
import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.s3.S3Client;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UploadServiceImplTest {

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
}
