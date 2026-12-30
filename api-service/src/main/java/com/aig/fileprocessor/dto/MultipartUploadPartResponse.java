package com.aig.fileprocessor.dto;

import java.net.URL;
import java.time.Instant;

public record MultipartUploadPartResponse(
        int partNumber,
        URL uploadUrl,
        Instant expiresAt) {
}
