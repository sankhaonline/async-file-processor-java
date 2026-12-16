package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.StringReader;
import java.util.Map;
import java.util.regex.Pattern;

public class CsvProcessor implements FileProcessor {

    private static final Pattern DECIMAL_NUMBER_PATTERN =
            Pattern.compile(
                    "[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?");

    @Override
    public FileProcessingResult process(
            String content) {

        long rowCount = 0;
        long validRows = 0;
        long invalidRows = 0;
        double sum = 0;

        try (
                CSVParser parser =
                        CSVFormat.DEFAULT
                                .builder()
                                .setHeader()
                                .setSkipHeaderRecord(true)
                                .build()
                                .parse(
                                        new StringReader(content))
        ) {

            for (CSVRecord record : parser) {

                rowCount++;

                if (!record.isConsistent()) {
                    invalidRows++;
                    continue;
                }

                try {

                    String rawAmount =
                            record.get("amount").trim();
                    if (!DECIMAL_NUMBER_PATTERN.matcher(rawAmount).matches()) {
                        invalidRows++;
                        continue;
                    }

                    double amount =
                            Double.parseDouble(
                                    rawAmount);

                    if (!Double.isFinite(amount)) {
                        throw new NumberFormatException(
                                "Amount must be a finite number");
                    }

                    sum += amount;
                    validRows++;

                } catch (Exception e) {
                    invalidRows++;
                }
            }

        } catch (Exception e) {
            throw new ProcessingException(
                    "CSV processing failed",
                    e);
        }

        return new FileProcessingResult(
                "CSV",
                Map.of(
                        "rowCount", rowCount,
                        "validRows", validRows,
                        "invalidRows", invalidRows,
                        "sum", sum,
                        "average",
                        validRows == 0
                                ? 0
                                : sum / validRows
                )
        );
    }
}