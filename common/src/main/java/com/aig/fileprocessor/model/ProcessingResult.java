package com.aig.fileprocessor.model;

public record ProcessingResult(
        long rowCount,
        long validRows,
        long invalidRows,
        double sum,
        double average
) {
}