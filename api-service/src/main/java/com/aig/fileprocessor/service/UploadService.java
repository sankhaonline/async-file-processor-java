package com.aig.fileprocessor.service;

import com.aig.fileprocessor.dto.UploadResponse;
import com.aig.fileprocessor.dto.MultipartUploadPartResponse;
import com.aig.fileprocessor.dto.MultipartUploadRequest;
import com.aig.fileprocessor.dto.MultipartUploadResponse;
import com.aig.fileprocessor.dto.CompleteMultipartUploadRequest;
import org.springframework.web.multipart.MultipartFile;

public interface UploadService {
    default UploadResponse upload(MultipartFile file, String idempotencyKey) {
        return upload(file, idempotencyKey, "legacy");
    }

    UploadResponse upload(
            MultipartFile file,
            String idempotencyKey,
            String ownerId);

    MultipartUploadResponse createMultipartUpload(
            MultipartUploadRequest request,
            String idempotencyKey,
            String ownerId);

    MultipartUploadPartResponse presignMultipartPart(
            String jobId,
            int partNumber,
            String ownerId);

    UploadResponse completeMultipartUpload(
            String jobId,
            CompleteMultipartUploadRequest request,
            String ownerId);

    void abortMultipartUpload(String jobId, String ownerId);
}