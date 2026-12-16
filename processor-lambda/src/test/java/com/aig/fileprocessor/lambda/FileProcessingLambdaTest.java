package com.aig.fileprocessor.lambda;

import com.amazonaws.services.lambda.runtime.events.S3Event;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification;
import com.aig.fileprocessor.model.FileProcessingResult;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.ProcessingClaimResult;
import com.aig.fileprocessor.processor.FileProcessor;
import com.aig.fileprocessor.processor.FileProcessorFactory;
import com.aig.fileprocessor.service.JobStatusService;
import com.aig.fileprocessor.service.S3FileService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileProcessingLambdaTest {

    @Test
    void malformedObjectKeyErrorDoesNotExposeTheKey() {
        String objectKey = "untrusted-name.csv";
        S3EventNotification.S3Entity s3Entity =
                new S3EventNotification.S3Entity(
                        "1.0",
                        new S3EventNotification.S3BucketEntity(
                                "bucket",
                                null,
                                "arn:aws:s3:::bucket"),
                        new S3EventNotification.S3ObjectEntity(
                                objectKey,
                                4L,
                                "etag",
                                "version",
                                "sequencer"),
                        "configuration");
        S3EventNotification.S3EventNotificationRecord record =
                new S3EventNotification.S3EventNotificationRecord(
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        s3Entity,
                        null);
        FileProcessingLambda lambda = new FileProcessingLambda(
                mock(S3FileService.class),
                mock(JobStatusService.class),
                mock(FileProcessorFactory.class));

        var exception = assertThrows(
                IllegalArgumentException.class,
                () -> lambda.handleRequest(new S3Event(List.of(record)), null));

        assertEquals("Invalid object key", exception.getMessage());
    }

    @Test
    void processesRemainingRecordsWhenOneRecordFails() {
        JobStatusService jobStatusService = mock(JobStatusService.class);
        S3FileService s3FileService = mock(S3FileService.class);
        FileProcessorFactory processorFactory =
                mock(FileProcessorFactory.class);
        FileProcessor processor = mock(FileProcessor.class);

        Job job = new Job();
        job.setCorrelationId("correlation-1");
        when(jobStatusService.getJob("job-2")).thenReturn(job);
        when(jobStatusService.claimForProcessing(
                eq("job-2"),
                eq(3),
                anyLong()))
                .thenReturn(ProcessingClaimResult.CLAIMED);
        when(s3FileService.getObjectSize("bucket", "job-2/file.txt"))
                .thenReturn(4L);
        when(s3FileService.readObject("bucket", "job-2/file.txt"))
                .thenReturn("text");
        when(processorFactory.getProcessor(anyString()))
                .thenReturn(processor);
        FileProcessingResult result =
                new FileProcessingResult("TEXT", Map.of("wordCount", 1L));
        when(processor.process("text")).thenReturn(result);

        S3EventNotification.S3Entity s3Entity =
                new S3EventNotification.S3Entity(
                        "1.0",
                        new S3EventNotification.S3BucketEntity(
                                "bucket",
                                null,
                                "arn:aws:s3:::bucket"),
                        new S3EventNotification.S3ObjectEntity(
                                "job-2%2Ffile.txt",
                                4L,
                                "etag",
                                "version",
                                "sequencer"),
                        "configuration");
        S3EventNotification.S3EventNotificationRecord invalidRecord =
                new S3EventNotification.S3EventNotificationRecord(
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null);
        S3EventNotification.S3EventNotificationRecord validRecord =
                new S3EventNotification.S3EventNotificationRecord(
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        s3Entity,
                        null);
        S3Event event = new S3Event(List.of(invalidRecord, validRecord));

        FileProcessingLambda lambda = new FileProcessingLambda(
                s3FileService,
                jobStatusService,
                processorFactory);

        assertThrows(
                NullPointerException.class,
                () -> lambda.handleRequest(event, null));
        verify(jobStatusService).markDone("job-2", result);
    }
}
