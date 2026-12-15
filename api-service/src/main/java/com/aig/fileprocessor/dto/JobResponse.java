package com.aig.fileprocessor.dto;

import com.aig.fileprocessor.model.JobStatus;
import com.fasterxml.jackson.databind.JsonNode;

public record JobResponse(
        String jobId,
        JobStatus status,
        JsonNode result,
        String errorMessage
) {
}