package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JsonLinesProcessorTest {

    @Test
    void countsTrailingJsonContentAsAnInvalidRecord() {
        FileProcessingResult result =
                new JsonLinesProcessor().process(
                        "{\"id\":1,\"name\":\"valid\"}\n"
                                + "{\"id\":2,\"name\":\"invalid\"} trailing");

        assertEquals(1L, result.getMetrics().get("validRecords"));
        assertEquals(1L, result.getMetrics().get("invalidRecords"));
    }

    @Test
    void countsBlankLinesButNotTheFinalLineTerminatorAsRecords() {
        String validRecord = "{\"id\":1,\"name\":\"valid\"}";

        FileProcessingResult finalTerminatorResult =
                new JsonLinesProcessor().process(validRecord + "\n");
        assertEquals(1, finalTerminatorResult.getMetrics().get("totalRecords"));
        assertEquals(0L, finalTerminatorResult.getMetrics().get("invalidRecords"));

        FileProcessingResult blankLineResult =
                new JsonLinesProcessor().process(validRecord + "\n\n");
        assertEquals(2, blankLineResult.getMetrics().get("totalRecords"));
        assertEquals(1L, blankLineResult.getMetrics().get("invalidRecords"));
    }
}
