package com.aig.fileprocessor.controller;

import com.aig.fileprocessor.dto.UploadResponse;
import com.aig.fileprocessor.service.UploadService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/files")
public class FileUploadController {

    private final UploadService uploadService;

    public FileUploadController(UploadService uploadService) {
        this.uploadService = uploadService;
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
            MultipartFile file) {

        UploadResponse response =
                uploadService.upload(
                        file,
                        idempotencyKey);

        return ResponseEntity.ok(response);
    }
}