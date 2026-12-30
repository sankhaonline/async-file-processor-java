package com.aig.fileprocessor.controller;

import com.aig.fileprocessor.dto.UploadResponse;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.service.UploadService;
import com.aig.fileprocessor.security.AuthenticatedOwner;
import org.springframework.security.oauth2.jwt.Jwt;
import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.time.Instant;

class FileUploadControllerTest {

    @Test
    void propagatesTheAuthenticatedSubject() {
        UploadService service = mock(UploadService.class);
        MultipartFile file = mock(MultipartFile.class);
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("owner-1")
                .issuedAt(Instant.now())
                .build();
        new FileUploadController(service, new AuthenticatedOwner()).upload(null, file, jwt);

        verify(service).upload(file, null, "owner-1");
    }

    @Test
    void delegatesUploadAndReturnsTheServiceResponse() {
        UploadService uploadService = mock(UploadService.class);
        MultipartFile file = mock(MultipartFile.class);
        UploadResponse expected =
                new UploadResponse("job-1", JobStatus.PENDING, "corr-1");
        when(uploadService.upload(file, "retry-1")).thenReturn(expected);

        var response = new FileUploadController(uploadService)
                .upload("retry-1", file);

        assertSame(expected, response.getBody());
        verify(uploadService).upload(file, "retry-1");
    }
}
