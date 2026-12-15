package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Map;

public class JsonProcessor implements FileProcessor {

    private final ObjectMapper mapper =
            new ObjectMapper()
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    @Override
    public FileProcessingResult process(String content) {
        JsonNode root;
        try {
            root = mapper.readTree(content);
        } catch (JsonProcessingException exception) {
            throw new ProcessingException("Invalid JSON document", exception);
        }

        if (root == null || root.isNull()) {
            throw new ProcessingException(
                    "JSON document must be an object or an array");
        }

        int totalRecords;
        long validRecords = 0;
        long invalidRecords = 0;

        if (root.isArray()) {
            totalRecords = root.size();
            for (JsonNode record : root) {
                if (JsonRecordValidator.isValid(record)) {
                    validRecords++;
                } else {
                    invalidRecords++;
                }
            }
        } else if (root.isObject()) {
            totalRecords = 1;
            if (JsonRecordValidator.isValid(root)) {
                validRecords++;
            } else {
                invalidRecords++;
            }
        } else {
            throw new ProcessingException(
                    "JSON document must be an object or an array");
        }

        return new FileProcessingResult(
                "JSON",
                Map.of(
                        "totalRecords", totalRecords,
                        "validRecords", validRecords,
                        "invalidRecords", invalidRecords));
    }
}
