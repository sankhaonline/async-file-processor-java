package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.Map;

public class JsonLinesProcessor
        implements FileProcessor {

    private final ObjectMapper mapper =
            new ObjectMapper()
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    @Override
    public FileProcessingResult process(
            String content) {
        return process(new StringReader(content));
    }

    public FileProcessingResult process(Reader content) {
        long valid = 0;
        long invalid = 0;
        int total = 0;
        try {
            BufferedReader reader = content instanceof BufferedReader buffered
                    ? buffered : new BufferedReader(content);
            String line;
            while ((line = reader.readLine()) != null) {
                total++;

                try {
                    JsonNode node = mapper.readTree(line);
                    if (JsonRecordValidator.isValid(node)) {
                        valid++;
                    } else {
                        invalid++;
                    }
                } catch (Exception e) {
                    invalid++;
                }
            }
        } catch (IOException exception) {
            throw new ProcessingException("JSON Lines processing failed", exception);
        }

        return new FileProcessingResult(
                "JSONL",
                Map.of(
                        "totalRecords",
                        total,

                        "validRecords",
                        valid,

                        "invalidRecords",
                        invalid
                )
        );
    }
}