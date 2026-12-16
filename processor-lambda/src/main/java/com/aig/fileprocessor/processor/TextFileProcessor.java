package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TextFileProcessor
        implements FileProcessor {

    private static final int TOP_N = 5;
    private static final Pattern WORD_PATTERN =
            Pattern.compile("[\\p{L}\\p{N}]+");

    @Override
    public FileProcessingResult process(
            String content) {

        Matcher matcher =
                WORD_PATTERN.matcher(content.toLowerCase(Locale.ROOT));
        Map<String, Long> frequency = new HashMap<>();
        long wordCount = 0;
        while (matcher.find()) {
            frequency.merge(matcher.group(), 1L, Long::sum);
            wordCount++;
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