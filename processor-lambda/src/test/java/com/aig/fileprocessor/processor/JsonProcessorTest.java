package com.aig.fileprocessor.processor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JsonProcessorTest {

    private final FileProcessor processor =
            new FileProcessorFactory().getProcessor("sample.json");

    @Test
    void processesAnArrayAndCountsInvalidRecords() {
        var result = processor.process("""
                [
                  {"id": 1, "name": "Ada"},
                  {"id": 2, "name": "Grace"},
                  {"id": "invalid", "name": "Invalid"},
                  null
                ]
                """);

        assertEquals("JSON", result.getFileType());
        assertEquals(4, result.getMetrics().get("totalRecords"));
        assertEquals(2L, result.getMetrics().get("validRecords"));
        assertEquals(2L, result.getMetrics().get("invalidRecords"));
    }

    @Test
    void processesASingleRecordObject() {
        var result = processor.process("""
                {"id": 1, "name": "Ada", "extra": true}
                """);

        assertEquals("JSON", result.getFileType());
        assertEquals(1, result.getMetrics().get("totalRecords"));
        assertEquals(1L, result.getMetrics().get("validRecords"));
        assertEquals(0L, result.getMetrics().get("invalidRecords"));
    }

    @Test
    void rejectsMalformedJsonAndTrailingDocuments() {
        assertThrows(ProcessingException.class,
                () -> processor.process("{\"id\": 1"));
        assertThrows(ProcessingException.class,
                () -> processor.process(
                        "{\"id\":1,\"name\":\"Ada\"} {\"id\":2,\"name\":\"Grace\"}"));
    }

    @Test
    void rejectsTopLevelValuesThatAreNotObjectsOrArrays() {
        assertThrows(ProcessingException.class,
                () -> processor.process("\"record\""));
        assertThrows(ProcessingException.class,
                () -> processor.process("null"));
    }
}
