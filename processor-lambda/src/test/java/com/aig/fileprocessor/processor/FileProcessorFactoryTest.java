package com.aig.fileprocessor.processor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FileProcessorFactoryTest {

    private final FileProcessorFactory factory = new FileProcessorFactory();

    @Test
    void selectsProcessorByCaseInsensitiveFileExtension() {
        assertInstanceOf(CsvProcessor.class, factory.getProcessor("input.CSV"));
        assertInstanceOf(
                JsonLinesProcessor.class,
                factory.getProcessor("input.jsonl"));
        assertInstanceOf(JsonProcessor.class, factory.getProcessor("input.json"));
        assertInstanceOf(
                TextFileProcessor.class,
                factory.getProcessor("input.txt"));
    }

    @Test
    void rejectsUnsupportedFileExtensions() {
        var exception = assertThrows(
                ProcessingException.class,
                () -> factory.getProcessor("input.xml"));

        org.junit.jupiter.api.Assertions.assertEquals(
                "Unsupported file type: input.xml",
                exception.getMessage());
    }
}
