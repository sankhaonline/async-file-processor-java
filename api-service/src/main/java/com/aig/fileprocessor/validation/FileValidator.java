package com.aig.fileprocessor.validation;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.util.Locale;
import java.util.Set;

@Component
public class FileValidator {

    private static final Set<String> ALLOWED_EXTENSIONS =
            Set.of(
                    ".csv",
                    ".json",
                    ".jsonl",
                    ".txt"
            );

    private static final Set<String> ALLOWED_CONTENT_TYPES =
            Set.of(
                    "text/csv",
                    "application/csv",
                    "application/vnd.ms-excel",
                    "application/json",
                    "application/jsonl",
                    "application/x-ndjson",
                    "application/jsonlines",
                    "text/plain",
                    "application/octet-stream"
            );

    private final long maxFileSizeBytes;

    public FileValidator(
            @Value("${app.upload.max-file-size-bytes:9437184}")
            long maxFileSizeBytes) {
        this.maxFileSizeBytes = maxFileSizeBytes;
    }

    public void validate(MultipartFile file) {

        validateNotNull(file);

        validateNotEmpty(file);

        validateMetadata(
                file.getOriginalFilename(),
                file.getContentType(),
                file.getSize(),
                false);
    }

    public void validateMetadata(
            String fileName,
            String contentType,
            long fileSizeBytes) {

        validateMetadata(fileName, contentType, fileSizeBytes, true);
    }

    private void validateMetadata(
            String fileName,
            String contentType,
            long fileSizeBytes,
            boolean requireContentType) {

        if (fileSizeBytes <= 0) {
            throw new IllegalArgumentException("File cannot be empty");
        }

        if (fileSizeBytes > maxFileSizeBytes) {
            throw new IllegalArgumentException(
                    String.format(
                            "File size exceeds maximum allowed size of %d bytes",
                            maxFileSizeBytes));
        }

        validateFileName(fileName);
        validateContentType(contentType, requireContentType);
    }

    private void validateNotNull(
            MultipartFile file) {

        if (file == null) {
            throw new IllegalArgumentException(
                    "File is required");
        }
    }

    private void validateNotEmpty(
            MultipartFile file) {

        if (file.isEmpty()) {
            throw new IllegalArgumentException(
                    "File cannot be empty");
        }
    }

    private void validateFileName(
            String fileName) {

        if (fileName == null ||
                fileName.isBlank()) {

            throw new IllegalArgumentException(
                    "File name is missing");
        }

        if (fileName.contains("/") || fileName.contains("\\")) {
            throw new IllegalArgumentException(
                    "File name must not contain path separators");
        }

        String normalized =
                fileName.toLowerCase(Locale.ROOT);

        boolean supported =
                ALLOWED_EXTENSIONS.stream()
                        .anyMatch(
                                normalized::endsWith);

        if (!supported) {

            throw new IllegalArgumentException(
                    "Unsupported file type. Allowed types: .csv, .json, .jsonl, .txt");
        }
    }

    private void validateContentType(
            String contentType,
            boolean required) {

        if (contentType == null ||
                contentType.isBlank()) {
            if (required) {
                throw new IllegalArgumentException(
                        "Content type is required");
            }
            return;
        }

        String mediaType = contentType.split(";", 2)[0]
                .trim()
                .toLowerCase(Locale.ROOT);
        if (!ALLOWED_CONTENT_TYPES.contains(mediaType)) {

            throw new IllegalArgumentException(
                    "Unsupported content type: "
                            + contentType);
        }
    }
}