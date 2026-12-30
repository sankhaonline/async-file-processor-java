package com.aig.fileprocessor.dto;

public record MultipartUploadRequest(
        String fileName,
        String contentType,
        long fileSizeBytes) {
}
