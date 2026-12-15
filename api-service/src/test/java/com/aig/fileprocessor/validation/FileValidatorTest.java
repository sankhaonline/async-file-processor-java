package com.aig.fileprocessor.validation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
}
