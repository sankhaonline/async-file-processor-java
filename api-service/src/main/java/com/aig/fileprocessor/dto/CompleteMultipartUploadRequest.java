package com.aig.fileprocessor.dto;

import java.util.List;

public record CompleteMultipartUploadRequest(
        List<CompletedPart> parts) {
    public record CompletedPart(int partNumber, String eTag) {
    }
}
