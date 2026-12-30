package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;
import org.junit.jupiter.api.Test;

import java.io.Reader;
import java.io.StringReader;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CsvProcessorTest {

    @Test
    void processesCsvFromAReaderAndRejectsReadErrors() {
        var processor = new CsvProcessor();
        assertEquals(
                processor.process("amount\n1\n2\n").getMetrics(),
                processor.process(new StringReader("amount\n1\n2\n")).getMetrics());
        Reader failingReader = new Reader() {
            @Override
            public int read(char[] buffer, int offset, int length) throws IOException {
                throw new IOException("read failed");
            }

            @Override
            public void close() {
            }
        };
        assertThrows(ProcessingException.class, () -> processor.process(failingReader));
    }

    @Test
    void countsNonFiniteAmountsAsInvalidWithoutAffectingAggregates() {
        FileProcessingResult result =
                new CsvProcessor().process(
                        "amount\n10\nNaN\nInfinity\n");

        assertEquals(3L, result.getMetrics().get("rowCount"));
        assertEquals(1L, result.getMetrics().get("validRows"));
        assertEquals(2L, result.getMetrics().get("invalidRows"));
        assertEquals("10", result.getMetrics().get("sum"));
        assertEquals("10", result.getMetrics().get("average"));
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
        assertEquals("10", result.getMetrics().get("sum"));
        assertEquals("10", result.getMetrics().get("average"));
    }

    @Test
    void acceptsDecimalNotationOnlyForAmountFields() {
        FileProcessingResult result =
                new CsvProcessor().process(
                        "amount\n0x10\n0x1.0p4\n1.5e1\n");

        assertEquals(3L, result.getMetrics().get("rowCount"));
        assertEquals(1L, result.getMetrics().get("validRows"));
        assertEquals(2L, result.getMetrics().get("invalidRows"));
        assertEquals("15", result.getMetrics().get("sum"));
        assertEquals("15", result.getMetrics().get("average"));
    }

    @Test
    void sumsDecimalAmountsPrecisely() {
        FileProcessingResult result =
                new CsvProcessor().process(
                        "amount\n0.1\n0.2\n");

        assertEquals(
                "0.3",
                result.getMetrics().get("sum"));
        assertEquals(
                "0.15",
                result.getMetrics().get("average"));
    }

    @Test
    void avoidsOverflowWhenSummingFiniteAmounts() {
        FileProcessingResult result =
                new CsvProcessor().process(
                        "amount\n1e308\n1e308\n");

        assertEquals("2" + "0".repeat(308), result.getMetrics().get("sum"));
        assertEquals("1" + "0".repeat(308), result.getMetrics().get("average"));
    }

    @Test
    void roundsRepeatingAveragesTo34SignificantDigits() {
        var result = new CsvProcessor().process("amount\n1\n0\n0\n");
        assertEquals("0.3333333333333333333333333333333333",
                result.getMetrics().get("average"));
    }
}
