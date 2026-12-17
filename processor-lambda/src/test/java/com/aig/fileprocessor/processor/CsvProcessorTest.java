package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CsvProcessorTest {

    @Test
    void countsNonFiniteAmountsAsInvalidWithoutAffectingAggregates() {
        FileProcessingResult result =
                new CsvProcessor().process(
                        "amount\n10\nNaN\nInfinity\n");

        assertEquals(3L, result.getMetrics().get("rowCount"));
        assertEquals(1L, result.getMetrics().get("validRows"));
        assertEquals(2L, result.getMetrics().get("invalidRows"));
        assertEquals(new BigDecimal("10"), result.getMetrics().get("sum"));
        assertEquals(new BigDecimal("10"), result.getMetrics().get("average"));
    }

    @Test
    void countsRowsWithInconsistentColumnCountsAsInvalid() {
        FileProcessingResult result =
                new CsvProcessor().process(
                        "amount,description\n"
                                + "10,valid\n"
                                + "20\n"
                                + "30,extra,unexpected\n");

        assertEquals(3L, result.getMetrics().get("rowCount"));
        assertEquals(1L, result.getMetrics().get("validRows"));
        assertEquals(2L, result.getMetrics().get("invalidRows"));
        assertEquals(new BigDecimal("10"), result.getMetrics().get("sum"));
        assertEquals(new BigDecimal("10"), result.getMetrics().get("average"));
    }

    @Test
    void acceptsDecimalNotationOnlyForAmountFields() {
        FileProcessingResult result =
                new CsvProcessor().process(
                        "amount\n0x10\n0x1.0p4\n1.5e1\n");

        assertEquals(3L, result.getMetrics().get("rowCount"));
        assertEquals(1L, result.getMetrics().get("validRows"));
        assertEquals(2L, result.getMetrics().get("invalidRows"));
        assertEquals(new BigDecimal("15"), result.getMetrics().get("sum"));
        assertEquals(new BigDecimal("15"), result.getMetrics().get("average"));
    }

    @Test
    void sumsDecimalAmountsPrecisely() {
        FileProcessingResult result =
                new CsvProcessor().process(
                        "amount\n0.1\n0.2\n");

        assertEquals(
                new BigDecimal("0.3"),
                result.getMetrics().get("sum"));
        assertEquals(
                new BigDecimal("0.15"),
                result.getMetrics().get("average"));
    }

    @Test
    void avoidsOverflowWhenSummingFiniteAmounts() {
        FileProcessingResult result =
                new CsvProcessor().process(
                        "amount\n1e308\n1e308\n");

        assertEquals(
                0,
                new BigDecimal("2e308").compareTo(
                        (BigDecimal) result.getMetrics().get("sum")));
        assertEquals(
                0,
                new BigDecimal("1e308").compareTo(
                        (BigDecimal) result.getMetrics().get("average")));
    }
}
