package com.aig.fileprocessor.lambda;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.S3Event;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification;
import com.aig.fileprocessor.model.FileProcessingResult;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.ProcessingClaimResult;
import com.aig.fileprocessor.processor.FileProcessor;
import com.aig.fileprocessor.processor.FileProcessorFactory;
import com.aig.fileprocessor.repository.DynamoJobRepository;
import com.aig.fileprocessor.service.JobStatusService;
import com.aig.fileprocessor.service.S3FileService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

public class FileProcessingLambda
        implements RequestHandler<S3Event, Void> {

    private static final int MAXIMUM_RETRIES = Integer.parseInt(
            System.getenv().getOrDefault("MAXIMUM_RETRIES", "2"));
    private static final int MAXIMUM_ATTEMPTS = MAXIMUM_RETRIES + 1;
    private static final long PROCESSING_LEASE_SECONDS = 70;
    private static final long DEFAULT_MAX_FILE_SIZE_BYTES = 10_485_760L;

    private static final Logger LOGGER =
            LoggerFactory.getLogger(
                    FileProcessingLambda.class);

    private final S3FileService s3FileService;
    private final JobStatusService jobStatusService;
    private final FileProcessorFactory processorFactory;

    public FileProcessingLambda() {
        this(
                new S3FileService(),
                new JobStatusService(new DynamoJobRepository()),
                new FileProcessorFactory());
    }

    FileProcessingLambda(
            S3FileService s3FileService,
            JobStatusService jobStatusService,
            FileProcessorFactory processorFactory) {
        this.s3FileService = s3FileService;
        this.jobStatusService = jobStatusService;
        this.processorFactory = processorFactory;
    }

    @Override
    public Void handleRequest(
            S3Event event,
            Context context) {

        if (event == null ||
                event.getRecords() == null ||
                event.getRecords().isEmpty()) {

            LOGGER.warn(
                    "Received empty event");

            return null;
        }

        RuntimeException processingFailure = null;
        for (S3EventNotification.S3EventNotificationRecord record
                : event.getRecords()) {
            try {
                processRecord(record);
            } catch (RuntimeException exception) {
                if (processingFailure == null) {
                    processingFailure = exception;
                } else {
                    processingFailure.addSuppressed(exception);
                }
            }
        }

        if (processingFailure != null) {
            throw processingFailure;
        }

        return null;
    }

    private void processRecord(
            S3EventNotification
                    .S3EventNotificationRecord record) {

        String bucketName =
                record.getS3()
                        .getBucket()
                        .getName();

        String objectKey =
                URLDecoder.decode(
                        record.getS3()
                                .getObject()
                                .getKey(),
                        StandardCharsets.UTF_8);

        String jobId =
                extractJobId(objectKey);

        try {

            Job job =
                    jobStatusService.getJob(jobId);

            String correlationId =
                    job.getCorrelationId();

            MDC.put(
                    "correlationId",
                    correlationId);

            LOGGER.info(
                    "Processing request started. jobId={}, bucket={}, objectKey={}",
                    jobId,
                    bucketName,
                    objectKey
            );

            ProcessingClaimResult claimResult =
                    jobStatusService
                            .claimForProcessing(
                                    jobId,
                                    MAXIMUM_ATTEMPTS,
                                    PROCESSING_LEASE_SECONDS);

            if (claimResult == ProcessingClaimResult.TERMINAL) {

                LOGGER.info(
                        "Job is already terminal. jobId={}",
                        jobId);

                return;
            }
            if (claimResult == ProcessingClaimResult.IN_PROGRESS) {
                throw new ProcessingInProgressException(jobId);
            }

            String content =
                    readValidatedObject(bucketName, objectKey, job);

            FileProcessor processor =
                    processorFactory.getProcessor(
                            objectKey);

            FileProcessingResult result =
                    processor.process(content);

            jobStatusService.markDone(
                    jobId,
                    result);

            LOGGER.info(
                    "Processing completed successfully. jobId={}",
                    jobId);

        } catch (ProcessingInProgressException exception) {
            throw exception;
        } catch (Exception exception) {

            LOGGER.error(
                    "Processing failed. jobId={}",
                    jobId,
                    exception);

            try {

                jobStatusService
                        .recordProcessingFailure(
                                jobId,
                                exception.getMessage(),
                                MAXIMUM_ATTEMPTS);

            } catch (Exception statusException) {

                LOGGER.error(
                        "Failed updating job status. jobId={}",
                        jobId,
                        statusException);
            }

            /*
             * Re-throw so Lambda retry policy
             * and DLQ can take over.
             */
            throw exception;

        } finally {

            MDC.clear();
        }

    }

    private String readValidatedObject(
            String bucketName,
            String objectKey,
            Job job) {

        long actualSize = s3FileService.getObjectSize(bucketName, objectKey);
        long maximumSize = Long.parseLong(System.getenv()
                .getOrDefault("MAX_FILE_SIZE_BYTES",
                        Long.toString(DEFAULT_MAX_FILE_SIZE_BYTES)));
        if (actualSize <= 0 || actualSize > maximumSize) {
            throw new IllegalArgumentException(
                    "Uploaded object size is outside the allowed range");
        }
        if (job.getFileSizeBytes() != null &&
                job.getFileSizeBytes() != actualSize) {
            throw new IllegalArgumentException(
                    "Uploaded object size does not match the declared file size");
        }
        return s3FileService.readObject(bucketName, objectKey);
    }

    private String extractJobId(
            String objectKey) {

        if (objectKey == null ||
                objectKey.isBlank()) {

            throw new IllegalArgumentException(
                    "Object key cannot be null or blank");
        }

        String[] parts =
                objectKey.split("/");

        if (parts.length < 2) {

            throw new IllegalArgumentException(
                    "Invalid object key: "
                            + objectKey);
        }

        return parts[0];
    }

    private static final class ProcessingInProgressException
            extends RuntimeException {

        private ProcessingInProgressException(String jobId) {
            super("Job is still processing: " + jobId);
        }
    }

}