package com.aig.fileprocessor.processor;



public class FileProcessorFactory {

    public FileProcessor getProcessor(
            String fileName) {

        String lower =
                fileName.toLowerCase();

        if (lower.endsWith(".csv")) {
            return new CsvProcessor();
        }

        if (lower.endsWith(".jsonl")) {
            return new JsonLinesProcessor();
        }

        if (lower.endsWith(".json")) {
            return new JsonProcessor();
        }

        if (lower.endsWith(".txt")) {
            return new TextFileProcessor();
        }

        throw new ProcessingException(
                "Unsupported file type: "
                        + fileName);
    }
}