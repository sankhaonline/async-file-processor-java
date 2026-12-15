package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Map;

public class JsonLinesProcessor
        implements FileProcessor {

    private final ObjectMapper mapper =
            new ObjectMapper()
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    @Override
    public FileProcessingResult process(
            String content) {

        long valid = 0;
        long invalid = 0;

        String[] lines =
                content.lines().toArray(String[]::new);

        for (String line : lines) {

            try {

                JsonNode node =
                        mapper.readTree(line);

                if (JsonRecordValidator.isValid(node)) {

                    valid++;

                } else {

                    invalid++;
                }

            } catch (Exception e) {

                invalid++;
            }
        }

        return new FileProcessingResult(
                "JSONL",
                Map.of(
                        "totalRecords",
                        lines.length,

                        "validRecords",
                        valid,

                        "invalidRecords",
                        invalid
                )
        );
    }
}