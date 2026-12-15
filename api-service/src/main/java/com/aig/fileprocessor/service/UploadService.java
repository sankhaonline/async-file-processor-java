package com.aig.fileprocessor.service;

import com.aig.fileprocessor.dto.UploadResponse;
import org.springframework.web.multipart.MultipartFile;

public interface UploadService {

    UploadResponse upload(
            MultipartFile file,
            String idempotencyKey);
}