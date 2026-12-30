package com.aig.fileprocessor.lambda;

import com.amazonaws.services.lambda.runtime.events.S3Event;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification;
import com.aig.fileprocessor.model.FileProcessingResult;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.ProcessingClaimResult;
import com.aig.fileprocessor.processor.FileProcessor;
import com.aig.fileprocessor.processor.FileProcessorFactory;
import com.aig.fileprocessor.processor.CsvProcessor;
import com.aig.fileprocessor.processor.JsonLinesProcessor;
import com.aig.fileprocessor.service.JobStatusService;
import com.aig.fileprocessor.service.S3FileService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileProcessingLambdaTest {

    @Test
    void streamsJsonLinesFromS3() {
        JobStatusService jobs = mock(JobStatusService.class);
        S3FileService s3 = mock(S3FileService.class);
        FileProcessorFactory factory = mock(FileProcessorFactory.class);
        Job job = new Job();
        job.setCorrelationId("corr");
        when(jobs.getJob("job-1")).thenReturn(job);
        when(jobs.claimForProcessing(eq("job-1"), eq(3), anyLong(), anyString()))
                .thenReturn(ProcessingClaimResult.CLAIMED);
        when(s3.getObjectSize("bucket", "job-1/input.jsonl")).thenReturn(20L);
        when(factory.getProcessor("job-1/input.jsonl")).thenReturn(new JsonLinesProcessor());
        when(s3.openObject("bucket", "job-1/input.jsonl"))
                .thenReturn(new ByteArrayInputStream(
                        "{\"id\":1,\"name\":\"A\"}\n".getBytes(StandardCharsets.UTF_8)));
        FileProcessingLambda lambda = new FileProcessingLambda(s3, jobs, factory);

        assertNull(lambda.handleRequest(new S3Event(List.of(record("job-1/input.jsonl", 20L))), null));
        verify(s3, never()).readObject(anyString(), anyString());
        verify(jobs).markDone(eq("job-1"), org.mockito.ArgumentMatchers.any(), anyString());
    }

    @Test
    void streamsCsvFromS3AndFailsOnMalformedUtf8() {
        JobStatusService jobs = mock(JobStatusService.class);
        S3FileService s3 = mock(S3FileService.class);
        FileProcessorFactory factory = mock(FileProcessorFactory.class);
        Job job = new Job();
        job.setCorrelationId("corr");
        when(jobs.getJob("job-1")).thenReturn(job);
        when(jobs.claimForProcessing(eq("job-1"), eq(3), anyLong(), anyString()))
                .thenReturn(ProcessingClaimResult.CLAIMED);
        when(s3.getObjectSize("bucket", "job-1/input.csv")).thenReturn(9L);
        when(factory.getProcessor("job-1/input.csv")).thenReturn(new CsvProcessor());
        when(s3.openObject("bucket", "job-1/input.csv"))
                .thenReturn(new ByteArrayInputStream("amount\n1\n".getBytes(StandardCharsets.UTF_8)))
                .thenReturn(new ByteArrayInputStream(new byte[]{(byte) 0xff}));
        FileProcessingLambda lambda = new FileProcessingLambda(s3, jobs, factory);

        assertNull(lambda.handleRequest(new S3Event(List.of(record("job-1/input.csv", 9L))), null));
        verify(s3, never()).readObject(anyString(), anyString());
        verify(jobs).markDone(eq("job-1"), org.mockito.ArgumentMatchers.any(), anyString());
        assertThrows(RuntimeException.class,
                () -> lambda.handleRequest(new S3Event(List.of(record("job-1/input.csv", 9L))), null));
        verify(jobs).recordProcessingFailure(
                eq("job-1"), anyString(), eq(3), anyString());
    }

    @Test
    void ignoresNullAndEmptyEvents() {
        JobStatusService jobStatusService = mock(JobStatusService.class);
        FileProcessingLambda lambda = new FileProcessingLambda(
                mock(S3FileService.class),
                jobStatusService,
                mock(FileProcessorFactory.class));

        assertNull(lambda.handleRequest(null, null));
        assertNull(lambda.handleRequest(new S3Event(List.of()), null));
        verify(jobStatusService, never()).getJob(anyString());
    }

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
                anyLong(),
                anyString()))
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
        verify(jobStatusService).markDone(eq("job-2"), eq(result), anyString());
    }

    @Test
    void skipsTerminalJobsAndRejectsAnActiveProcessingLease() {
        JobStatusService terminalService = mock(JobStatusService.class);
        Job terminalJob = new Job();
        terminalJob.setCorrelationId("corr");
        when(terminalService.getJob("job-1")).thenReturn(terminalJob);
        when(terminalService.claimForProcessing(
                eq("job-1"),
                eq(3),
                anyLong(),
                anyString()))
                .thenReturn(ProcessingClaimResult.TERMINAL);
        S3FileService terminalS3 = mock(S3FileService.class);
        FileProcessingLambda terminalLambda = new FileProcessingLambda(
                terminalS3,
                terminalService,
                mock(FileProcessorFactory.class));

        assertNull(terminalLambda.handleRequest(
                new S3Event(List.of(record("job-1/input.csv", 10L))),
                null));
        verify(terminalS3, never()).getObjectSize(anyString(), anyString());

        JobStatusService activeService = mock(JobStatusService.class);
        Job activeJob = new Job();
        activeJob.setCorrelationId("corr");
        when(activeService.getJob("job-2")).thenReturn(activeJob);
        when(activeService.claimForProcessing(
                eq("job-2"),
                eq(3),
                anyLong(),
                anyString()))
                .thenReturn(ProcessingClaimResult.IN_PROGRESS);
        FileProcessingLambda activeLambda = new FileProcessingLambda(
                mock(S3FileService.class),
                activeService,
                mock(FileProcessorFactory.class));

        var exception = assertThrows(
                RuntimeException.class,
                () -> activeLambda.handleRequest(
                        new S3Event(List.of(record("job-2/input.csv", 10L))),
                        null));

        org.junit.jupiter.api.Assertions.assertEquals(
                "Job is still processing: job-2",
                exception.getMessage());
        verify(activeService, never()).recordProcessingFailure(
                anyString(),
                anyString(),
                org.mockito.ArgumentMatchers.anyInt(),
                anyString());
    }

    @Test
    void doesNotRecordFailureWhenClaimFails() {
        JobStatusService service = mock(JobStatusService.class);
        Job job = new Job();
        job.setCorrelationId("corr");
        when(service.getJob("job-1")).thenReturn(job);
        when(service.claimForProcessing(eq("job-1"), eq(3), anyLong(), anyString()))
                .thenThrow(new IllegalStateException("claim unavailable"));
        FileProcessingLambda lambda = new FileProcessingLambda(
                mock(S3FileService.class), service, mock(FileProcessorFactory.class));

        assertThrows(IllegalStateException.class, () -> lambda.handleRequest(
                new S3Event(List.of(record("job-1/input.csv", 10L))), null));
        verify(service, never()).recordProcessingFailure(
                anyString(), anyString(), org.mockito.ArgumentMatchers.anyInt(), anyString());
    }

    @Test
    void rejectsInvalidAndMismatchedS3ObjectSizes() {
        assertSizeRejected(0L, 10L);
        assertSizeRejected(11L, 10L);
        assertSizeRejected(10L, 9L);
        assertSizeRejected(1_073_741_825L, 1_073_741_825L);
    }

    @Test
    void rethrowsProcessingFailureEvenWhenFailureStatusCannotBeSaved() {
        JobStatusService jobStatusService = mock(JobStatusService.class);
        Job job = new Job();
        job.setCorrelationId("corr");
        when(jobStatusService.getJob("job-1")).thenReturn(job);
        when(jobStatusService.claimForProcessing(
                eq("job-1"),
                eq(3),
                anyLong(),
                anyString()))
                .thenReturn(ProcessingClaimResult.CLAIMED);
        S3FileService s3FileService = mock(S3FileService.class);
        when(s3FileService.getObjectSize("bucket", "job-1/input.csv"))
                .thenThrow(new IllegalStateException("S3 unavailable"));
        org.mockito.Mockito.doThrow(new IllegalArgumentException("status unavailable"))
                .when(jobStatusService)
                .recordProcessingFailure(eq("job-1"), anyString(), eq(3), anyString());
        FileProcessingLambda lambda = new FileProcessingLambda(
                s3FileService,
                jobStatusService,
                mock(FileProcessorFactory.class));

        var exception = assertThrows(
                IllegalStateException.class,
                () -> lambda.handleRequest(
                        new S3Event(List.of(
                                record("job-1/input.csv", 10L))),
                        null));

        assertEquals("S3 unavailable", exception.getMessage());
        verify(jobStatusService).recordProcessingFailure(
                eq("job-1"),
                eq("S3 unavailable"),
                eq(3),
                anyString());
    }

    private static void assertSizeRejected(
            long actualSize,
            long declaredSize) {
        JobStatusService jobStatusService = mock(JobStatusService.class);
        Job job = new Job();
        job.setCorrelationId("corr");
        job.setFileSizeBytes(declaredSize);
        when(jobStatusService.getJob("job-1")).thenReturn(job);
        when(jobStatusService.claimForProcessing(
                eq("job-1"),
                eq(3),
                anyLong(),
                anyString()))
                .thenReturn(ProcessingClaimResult.CLAIMED);
        S3FileService s3FileService = mock(S3FileService.class);
        when(s3FileService.getObjectSize("bucket", "job-1/input.csv"))
                .thenReturn(actualSize);
        FileProcessingLambda lambda = new FileProcessingLambda(
                s3FileService,
                jobStatusService,
                mock(FileProcessorFactory.class));

        assertThrows(
                IllegalArgumentException.class,
                () -> lambda.handleRequest(
                        new S3Event(List.of(
                                record("job-1/input.csv", declaredSize))),
                        null));
        verify(jobStatusService).recordProcessingFailure(
                eq("job-1"),
                anyString(),
                eq(3),
                anyString());
    }

    private static S3EventNotification.S3EventNotificationRecord record(
            String objectKey,
            Long size) {
        S3EventNotification.S3Entity s3Entity =
                new S3EventNotification.S3Entity(
                        "1.0",
                        new S3EventNotification.S3BucketEntity(
                                "bucket",
                                null,
                                "arn:aws:s3:::bucket"),
                        new S3EventNotification.S3ObjectEntity(
                                objectKey,
                                size,
                                "etag",
                                "version",
                                "sequencer"),
                        "configuration");
        return new S3EventNotification.S3EventNotificationRecord(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                s3Entity,
                null);
    }
}
