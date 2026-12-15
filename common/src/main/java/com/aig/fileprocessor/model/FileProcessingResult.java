package com.aig.fileprocessor.model;

import java.util.Map;

public class FileProcessingResult {

    private String fileType;

    private Map<String, Object> metrics;

    public FileProcessingResult() {
    }

    public FileProcessingResult(
            String fileType,
            Map<String, Object> metrics) {

        this.fileType = fileType;
        this.metrics = metrics;
    }

    public String getFileType() {
        return fileType;
    }

    public void setFileType(String fileType) {
        this.fileType = fileType;
    }

    public Map<String, Object> getMetrics() {
        return metrics;
    }

    public void setMetrics(Map<String, Object> metrics) {
        this.metrics = metrics;
    }
}