package com.aig.fileprocessor.controller;

import com.aig.fileprocessor.dto.UploadResponse;
import com.aig.fileprocessor.dto.CompleteMultipartUploadRequest;
import com.aig.fileprocessor.dto.MultipartUploadPartResponse;
import com.aig.fileprocessor.dto.MultipartUploadRequest;
import com.aig.fileprocessor.dto.MultipartUploadResponse;
import com.aig.fileprocessor.security.AuthenticatedOwner;
import com.aig.fileprocessor.service.UploadService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.beans.factory.annotation.Autowired;

@RestController
@RequestMapping("/files")
public class FileUploadController {

    private final UploadService uploadService;
    private final AuthenticatedOwner authenticatedOwner;

    @Autowired
    public FileUploadController(UploadService uploadService, AuthenticatedOwner authenticatedOwner) {
        this.uploadService = uploadService;
        this.authenticatedOwner = authenticatedOwner;
    }

    FileUploadController(UploadService uploadService) {
        this(uploadService, new AuthenticatedOwner());
    }

    public ResponseEntity<UploadResponse> upload(
            String idempotencyKey,
            MultipartFile file) {
        return ResponseEntity.ok(uploadService.upload(file, idempotencyKey));
    }

    /**
     * Direct upload endpoint.
     *
     * Supported:
     * - csv
     * - json
     * - jsonl
     * - txt
     */
    @PostMapping(
            consumes = "multipart/form-data"
    )
    public ResponseEntity<UploadResponse> upload(

            @RequestHeader(
                    value = "X-Idempotency-Key",
                    required = false)
            String idempotencyKey,

            @RequestParam("file")
            MultipartFile file,
            @AuthenticationPrincipal Jwt jwt) {

        UploadResponse response =
                uploadService.upload(
                        file,
                        idempotencyKey,
                        authenticatedOwner.ownerId(jwt));

        return ResponseEntity.ok(response);
    }

    @PostMapping("/multipart")
    public MultipartUploadResponse createMultipartUpload(
            @RequestHeader(value = "X-Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody MultipartUploadRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return uploadService.createMultipartUpload(
                request, idempotencyKey, authenticatedOwner.ownerId(jwt));
    }

    @PostMapping("/multipart/{jobId}/parts/{partNumber}")
    public MultipartUploadPartResponse presignMultipartPart(
            @PathVariable String jobId,
            @PathVariable int partNumber,
            @AuthenticationPrincipal Jwt jwt) {
        return uploadService.presignMultipartPart(
                jobId, partNumber, authenticatedOwner.ownerId(jwt));
    }

    @PostMapping("/multipart/{jobId}/complete")
    public UploadResponse completeMultipartUpload(
            @PathVariable String jobId,
            @RequestBody CompleteMultipartUploadRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return uploadService.completeMultipartUpload(
                jobId, request, authenticatedOwner.ownerId(jwt));
    }

    @DeleteMapping("/multipart/{jobId}")
    public ResponseEntity<Void> abortMultipartUpload(
            @PathVariable String jobId,
            @AuthenticationPrincipal Jwt jwt) {
        uploadService.abortMultipartUpload(jobId, authenticatedOwner.ownerId(jwt));
        return ResponseEntity.noContent().build();
    }
}