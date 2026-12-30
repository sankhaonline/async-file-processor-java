package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;

public class TextFileProcessor
        implements FileProcessor {

    private static final int TOP_N = 5;
    private static final Pattern WORD_PATTERN =
            Pattern.compile("[\\p{L}\\p{N}]+");

    @Override
    public FileProcessingResult process(
            String content) {
        return process(new StringReader(content));
    }

    public FileProcessingResult process(Reader content) {
        Map<String, Long> frequency = new HashMap<>();
        long wordCount = 0;
        try {
            BufferedReader reader = content instanceof BufferedReader buffered
                    ? buffered : new BufferedReader(content);
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher matcher = WORD_PATTERN.matcher(line.toLowerCase(Locale.ROOT));
                while (matcher.find()) {
                    frequency.merge(matcher.group(), 1L, Long::sum);
                    wordCount++;
                }
            }
        } catch (IOException exception) {
            throw new ProcessingException("Text processing failed", exception);
        }

        Map<String, Long> topTokens = new LinkedHashMap<>();
        frequency.entrySet()
                .stream()
                .sorted(
                        Map.Entry
                                .<String, Long>
                                        comparingByValue()
                                .reversed()
                                .thenComparing(Map.Entry::getKey)
                )
                .limit(TOP_N)
                .forEach(entry -> topTokens.put(
                        entry.getKey(),
                        entry.getValue()));

        return new FileProcessingResult(
                "TEXT",
                Map.of(
                        "wordCount",
                        wordCount,
                        "topTokens",
                        topTokens
                )
        );
    }
}