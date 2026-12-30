package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.StringReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Map;
import java.util.regex.Pattern;

public class CsvProcessor implements FileProcessor {

    private static final Pattern DECIMAL_NUMBER_PATTERN =
            Pattern.compile(
                    "[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?");

    @Override
    public FileProcessingResult process(
            String content) {
        return process(new StringReader(content));
    }

    public FileProcessingResult process(Reader content) {

        long rowCount = 0;
        long validRows = 0;
        long invalidRows = 0;
        BigDecimal sum = BigDecimal.ZERO;

        try (
                CSVParser parser =
                        CSVFormat.DEFAULT
                                .builder()
                                .setHeader()
                                .setSkipHeaderRecord(true)
                                .get()
                                .parse(content)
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

                    double parsedAmount =
                            Double.parseDouble(
                                    rawAmount);

                    if (!Double.isFinite(parsedAmount)) {
                        throw new NumberFormatException(
                                "Amount must be a finite number");
                    }

                    BigDecimal amount = parsedAmount == 0
                            ? BigDecimal.ZERO
                            : new BigDecimal(rawAmount);
                    sum = sum.add(amount);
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
                        "sum", sum.stripTrailingZeros().toPlainString(),
                        "average",
                        (validRows == 0
                                ? BigDecimal.ZERO
                                : sum.divide(
                                        BigDecimal.valueOf(validRows),
                                        MathContext.DECIMAL128))
                                .stripTrailingZeros().toPlainString()
                )
        );
    }
}