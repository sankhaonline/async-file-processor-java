package com.aig.fileprocessor.validation;

import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileValidatorTest {

    @Test
    void keepsDirectLimitWhileAllowingLargeMultipartMetadata() throws IOException {
        FileValidator validator = new FileValidator(9, 1_073_741_824L);
        MultipartFile direct = mock(MultipartFile.class);
        when(direct.isEmpty()).thenReturn(false);
        when(direct.getOriginalFilename()).thenReturn("direct.csv");
        when(direct.getSize()).thenReturn(10L);
        when(direct.getBytes()).thenReturn(new byte[] {1});

        assertThrows(IllegalArgumentException.class, () -> validator.validate(direct));
        assertDoesNotThrow(() -> validator.validateMetadata(
                "large.csv", "text/csv", 1_073_741_824L));
        assertThrows(IllegalArgumentException.class, () -> validator.validateMetadata(
                "too-large.csv", "text/csv", 1_073_741_825L));
    }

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
    void validatesMultipartFilePresenceAndMetadata() throws IOException {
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
        when(file.getBytes()).thenReturn("{}".getBytes(StandardCharsets.UTF_8));
        assertDoesNotThrow(() -> validator.validate(file));
    }

    @Test
    void rejectsMalformedUtf8AtUpload() throws IOException {
        var validator = new FileValidator(10);
        MultipartFile invalid = mock(MultipartFile.class);
        when(invalid.getOriginalFilename()).thenReturn("input.txt");
        when(invalid.getContentType()).thenReturn("text/plain");
        when(invalid.getSize()).thenReturn(1L);
        when(invalid.getBytes()).thenReturn(new byte[] {(byte) 0xff});
        MultipartFile valid = mock(MultipartFile.class);
        when(valid.getOriginalFilename()).thenReturn("input.txt");
        when(valid.getContentType()).thenReturn("text/plain");
        when(valid.getSize()).thenReturn(2L);
        when(valid.getBytes()).thenReturn("ok".getBytes(StandardCharsets.UTF_8));

        assertThrows(IllegalArgumentException.class, () -> validator.validate(invalid));
        assertDoesNotThrow(() -> validator.validate(valid));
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
