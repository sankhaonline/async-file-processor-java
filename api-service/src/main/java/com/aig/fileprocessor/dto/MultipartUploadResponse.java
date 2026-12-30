package com.aig.fileprocessor.dto;

import com.aig.fileprocessor.model.JobStatus;

public record MultipartUploadResponse(
        String jobId,
        JobStatus status,
        String correlationId,
        long partSizeBytes,
        int partCount) {
}
