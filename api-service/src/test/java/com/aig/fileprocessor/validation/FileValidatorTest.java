package com.aig.fileprocessor.validation;

import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileValidatorTest {

    @Test
    void acceptsSupportedUploadMetadataWithinLimit() {
        assertDoesNotThrow(() ->
                new FileValidator(10).validateMetadata(
                        "input.csv",
                        "text/csv",
                        10));
    }

    @Test
    void acceptsCommonBrowserContentTypesForSupportedFiles() {
        FileValidator validator = new FileValidator(10);

        assertDoesNotThrow(() ->
                validator.validateMetadata(
                        "input.csv",
                        "application/vnd.ms-excel",
                        10));
        assertDoesNotThrow(() ->
                validator.validateMetadata(
                        "input.jsonl",
                        "application/jsonl",
                        10));
        assertDoesNotThrow(() ->
                validator.validateMetadata(
                        "input.json",
                        "application/json",
                        10));
        assertDoesNotThrow(() ->
                validator.validateMetadata(
                        "input.txt",
                        "application/octet-stream",
                        10));
        assertDoesNotThrow(() ->
                validator.validateMetadata(
                        "input.csv",
                        "text/csv; charset=UTF-8",
                        10));
    }

    @Test
    void rejectsUnsupportedTypeAndOversizedPresignedUpload() {
        assertThrows(IllegalArgumentException.class, () ->
                new FileValidator(10).validateMetadata(
                        "input.exe",
                        "application/octet-stream",
                        1));
        assertThrows(IllegalArgumentException.class, () ->
                new FileValidator(10).validateMetadata(
                        "input.csv",
                        "text/csv",
                        11));
    }

    @Test
    void rejectsPathsInUploadedFileName() {
        assertThrows(IllegalArgumentException.class, () ->
                new FileValidator(10).validateMetadata(
                        "../input.csv",
                        "text/csv",
                        1));
    }

    @Test
    void validatesMultipartFilePresenceAndMetadata() {
        FileValidator validator = new FileValidator(10);
        assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(null));

        MultipartFile empty = mock(MultipartFile.class);
        when(empty.isEmpty()).thenReturn(true);
        assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(empty));

        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getOriginalFilename()).thenReturn("input.JSON");
        when(file.getContentType()).thenReturn("application/json");
        when(file.getSize()).thenReturn(10L);
        assertDoesNotThrow(() -> validator.validate(file));
    }

    @Test
    void rejectsMissingMetadataAndUnsupportedContentTypes() {
        FileValidator validator = new FileValidator(10);

        assertThrows(
                IllegalArgumentException.class,
                () -> validator.validateMetadata(null, "text/csv", 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> validator.validateMetadata("input.csv", null, 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> validator.validateMetadata(
                        "input.csv",
                        "application/x-unknown",
                        1));
        assertThrows(
                IllegalArgumentException.class,
                () -> validator.validateMetadata("input.csv", "text/csv", 0));
    }
}
