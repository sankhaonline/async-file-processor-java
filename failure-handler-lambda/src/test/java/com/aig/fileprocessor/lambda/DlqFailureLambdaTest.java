package com.aig.fileprocessor.lambda;

import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.repository.DynamoJobRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DlqFailureLambdaTest {

    @Test
    void rejectsMalformedMessagesSoSqsCanRetryAndRedriveThem() {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        SQSEvent.SQSMessage message = new SQSEvent.SQSMessage();
        message.setMessageId("message-invalid");
        message.setBody("{not-json");
        SQSEvent event = new SQSEvent();
        event.setRecords(List.of(message));

        assertThrows(
                IllegalArgumentException.class,
                () -> new DlqFailureLambda(repository).handleRequest(event, null));
    }

    @Test
    void rejectsMessagesWithoutUsableS3Records() {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        SQSEvent.SQSMessage message = new SQSEvent.SQSMessage();
        message.setMessageId("message-missing-records");
        message.setBody("""
                {
                  "requestPayload": {},
                  "responseContext": {"functionError": "Unhandled"}
                }
                """);
        SQSEvent event = new SQSEvent();
        event.setRecords(List.of(message));

        assertThrows(
                IllegalArgumentException.class,
                () -> new DlqFailureLambda(repository).handleRequest(event, null));
    }

    @Test
    void rejectsMessagesWithAnEmptyS3RecordsArray() {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        SQSEvent.SQSMessage message = new SQSEvent.SQSMessage();
        message.setMessageId("message-empty-records");
        message.setBody("""
                {
                  "requestPayload": {"Records": []},
                  "responseContext": {"functionError": "Unhandled"}
                }
                """);
        SQSEvent event = new SQSEvent();
        event.setRecords(List.of(message));

        assertThrows(
                IllegalArgumentException.class,
                () -> new DlqFailureLambda(repository).handleRequest(event, null));
    }

    @Test
    void marksTheJobFailedFromAnAsyncFailureDestinationMessage() {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        when(repository.markFailedAfterRetries(
                eq("job-123"),
                contains("functionError=Unhandled"),
                org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(true);

        SQSEvent.SQSMessage message = new SQSEvent.SQSMessage();
        message.setMessageId("message-1");
        message.setBody("""
                {
                  "requestContext": {"approximateInvokeCount": 3},
                  "requestPayload": {
                    "Records": [{
                      "s3": {"object": {"key": "job-123%2Freport.csv"}}
                    }]
                  },
                  "responseContext": {"functionError": "Unhandled"}
                }
                """);
        SQSEvent event = new SQSEvent();
        event.setRecords(List.of(message));

        new DlqFailureLambda(repository).handleRequest(event, null);

        verify(repository).markFailedAfterRetries(
                eq("job-123"),
                contains("functionError=Unhandled"),
                org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void retriesTheQueueMessageWhileAnotherExecutionHasAnActiveLease() {
        DynamoJobRepository repository = mock(DynamoJobRepository.class);
        when(repository.markFailedAfterRetries(
                eq("job-123"),
                contains("functionError=Unhandled"),
                org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(false);
        Job processing = new Job();
        processing.setStatus(JobStatus.PROCESSING);
        processing.setProcessingLeaseUntilEpochSeconds(
                Instant.now().getEpochSecond() + 60);
        when(repository.findById("job-123"))
                .thenReturn(Optional.of(processing));

        SQSEvent.SQSMessage message = new SQSEvent.SQSMessage();
        message.setMessageId("message-2");
        message.setBody("""
                {
                  "requestContext": {"approximateInvokeCount": 3},
                  "requestPayload": {
                    "Records": [{
                      "s3": {"object": {"key": "job-123%2Freport.csv"}}
                    }]
                  },
                  "responseContext": {"functionError": "Unhandled"}
                }
                """);
        SQSEvent event = new SQSEvent();
        event.setRecords(List.of(message));

        assertThrows(
                IllegalStateException.class,
                () -> new DlqFailureLambda(repository).handleRequest(event, null));
    }
}
