package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.Map;

public class JsonProcessor implements FileProcessor {

    private final ObjectMapper mapper =
            new ObjectMapper();

    @Override
    public FileProcessingResult process(String content) {
        return process(new StringReader(content));
    }

    public FileProcessingResult process(Reader content) {
        int totalRecords;
        long validRecords = 0;
        long invalidRecords = 0;
        try (JsonParser parser = mapper.getFactory().createParser(content)) {
            JsonToken first = parser.nextToken();
            if (first == JsonToken.START_ARRAY) {
                totalRecords = 0;
                while (parser.nextToken() != JsonToken.END_ARRAY) {
                    JsonNode record = mapper.readTree(parser);
                    totalRecords++;
                    if (JsonRecordValidator.isValid(record)) {
                        validRecords++;
                    } else {
                        invalidRecords++;
                    }
                }
            } else if (first == JsonToken.START_OBJECT) {
                JsonNode record = mapper.readTree(parser);
                totalRecords = 1;
                if (JsonRecordValidator.isValid(record)) {
                    validRecords = 1;
                } else {
                    invalidRecords = 1;
                }
            } else {
                throw new ProcessingException(
                        "JSON document must be an object or an array");
            }
            if (parser.nextToken() != null) {
                throw new ProcessingException("Invalid JSON document");
            }
        } catch (IOException | RuntimeException exception) {
            if (exception instanceof ProcessingException processingException) {
                throw processingException;
            }
            throw new ProcessingException("Invalid JSON document", exception);
        }

        return new FileProcessingResult(
                "JSON",
                Map.of(
                        "totalRecords", totalRecords,
                        "validRecords", validRecords,
                        "invalidRecords", invalidRecords));
    }
}
