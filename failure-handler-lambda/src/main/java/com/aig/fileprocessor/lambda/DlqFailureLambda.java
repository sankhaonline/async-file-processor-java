package com.aig.fileprocessor.lambda;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.repository.DynamoJobRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

public class DlqFailureLambda
        implements RequestHandler<SQSEvent, Void> {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(DlqFailureLambda.class);

    private final DynamoJobRepository jobRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DlqFailureLambda() {
        this(new DynamoJobRepository());
    }

    DlqFailureLambda(DynamoJobRepository jobRepository) {
        this.jobRepository = jobRepository;
    }

    @Override
    public Void handleRequest(SQSEvent event, Context context) {
        if (event == null || event.getRecords() == null) {
            return null;
        }

        for (SQSEvent.SQSMessage message : event.getRecords()) {
            processMessage(message);
        }

        return null;
    }

    private void processMessage(SQSEvent.SQSMessage message) {
        JsonNode failureRecord;
        try {
            failureRecord = objectMapper.readTree(message.getBody());
        } catch (JsonProcessingException exception) {
            LOGGER.error(
                    "Unable to parse asynchronous failure message. messageId={}",
                    message.getMessageId(),
                    exception);
            throw new IllegalArgumentException(
                    "Unable to parse asynchronous failure message: "
                            + message.getMessageId(),
                    exception);
        }

        JsonNode requestPayload = failureRecord.path("requestPayload");
        JsonNode records = requestPayload.path("Records");
        if (!records.isArray() || records.isEmpty()) {
            records = requestPayload.path("records");
        }
        if (!records.isArray()) {
            LOGGER.error(
                    "Failure message does not contain S3 records. messageId={}",
                    message.getMessageId());
            throw new IllegalArgumentException(
                    "Failure message does not contain S3 records: "
                            + message.getMessageId());
        }

        int invocationCount = failureRecord.path("requestContext")
                .path("approximateInvokeCount")
                .asInt();
        String functionError = failureRecord.path("responseContext")
                .path("functionError")
                .asText("unknown");
        String errorMessage = "Processing retries exhausted after "
                + invocationCount
                + " invocations (functionError="
                + functionError
                + ")";

        for (JsonNode record : records) {
            String encodedKey = record.path("s3")
                    .path("object")
                    .path("key")
                    .asText(null);
            if (encodedKey == null || encodedKey.isBlank()) {
                LOGGER.error(
                        "Failure message contains an S3 record without an object key. messageId={}",
                        message.getMessageId());
                throw new IllegalArgumentException(
                        "Failure message contains an S3 record without an object key: "
                                + message.getMessageId());
            }

            String objectKey = URLDecoder.decode(
                    encodedKey,
                    StandardCharsets.UTF_8);
            String jobId = extractJobId(objectKey);
            if (jobId == null) {
                LOGGER.error(
                        "Failure message contains an invalid object key. messageId={}",
                        message.getMessageId());
                throw new IllegalArgumentException(
                        "Failure message contains an invalid object key: "
                                + message.getMessageId());
            }

            markFailedAfterRetries(
                    jobId,
                    errorMessage,
                    invocationCount,
                    message.getMessageId());
        }
    }

    private void markFailedAfterRetries(
            String jobId,
            String errorMessage,
            int invocationCount,
            String messageId) {

        for (int attempt = 0; attempt < 2; attempt++) {
            long now = Instant.now().getEpochSecond();
            if (jobRepository.markFailedAfterRetries(
                    jobId,
                    errorMessage,
                    now)) {
                LOGGER.error(
                        "Job marked FAILED after asynchronous retries were exhausted. jobId={}, invocationCount={}",
                        jobId,
                        invocationCount);
                return;
            }

            Job currentJob = jobRepository.findById(jobId).orElse(null);
            if (currentJob == null
                    || currentJob.getStatus() == JobStatus.DONE
                    || currentJob.getStatus() == JobStatus.FAILED) {
                LOGGER.info(
                        "Job was already terminal or missing after retries. jobId={}",
                        jobId);
                return;
            }

            if (currentJob.getStatus() == JobStatus.PROCESSING
                    && currentJob.getProcessingLeaseUntilEpochSeconds() != null
                    && currentJob.getProcessingLeaseUntilEpochSeconds() > now) {
                throw new IllegalStateException(
                        "Job still has an active processing lease: " + jobId);
            }
        }

        throw new IllegalStateException(
                "Unable to finalize exhausted job after concurrent status changes: "
                        + messageId);
    }

    private static String extractJobId(String objectKey) {
        int separator = objectKey.indexOf('/');
        if (separator <= 0) {
            return null;
        }
        return objectKey.substring(0, separator);
    }
}
