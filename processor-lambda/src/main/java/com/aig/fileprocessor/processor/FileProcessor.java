package com.aig.fileprocessor.processor;

import com.aig.fileprocessor.model.FileProcessingResult;

public interface FileProcessor {

    FileProcessingResult process(String content);

}