package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TextFileProcessorTest {

    @Test
    void countsOnlyLetterAndNumberTokensIncludingUnicode() {
        FileProcessingResult result =
                new TextFileProcessor().process("!!Hello café 42");

        assertEquals(3L, result.getMetrics().get("wordCount"));
        assertEquals(
                Map.of("hello", 1L, "café", 1L, "42", 1L),
                result.getMetrics().get("topTokens"));
    }

    @Test
    void selectsTiedTopTokensUsingLexicalOrder() {
        FileProcessingResult result =
                new TextFileProcessor().process(
                        "foxtrot echo delta charlie bravo alpha");

        assertEquals(
                Map.of(
                        "alpha", 1L,
                        "bravo", 1L,
                        "charlie", 1L,
                        "delta", 1L,
                        "echo", 1L),
                result.getMetrics().get("topTokens"));
    }
}
