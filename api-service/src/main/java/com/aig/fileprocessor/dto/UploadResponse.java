package com.aig.fileprocessor.dto;

import com.aig.fileprocessor.model.JobStatus;

public record UploadResponse(
        String jobId,
        JobStatus status,
        String correlationId
) {
}