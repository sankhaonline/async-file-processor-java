package com.aig.fileprocessor.service;

import com.aig.fileprocessor.repository.JobRepository;
import com.aig.fileprocessor.validation.FileValidator;
import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.services.s3.S3Client;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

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
}
