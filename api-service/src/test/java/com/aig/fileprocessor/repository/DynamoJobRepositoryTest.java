package com.aig.fileprocessor.repository;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.Put;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DynamoJobRepositoryTest {

    @Test
    void savesFindsAndUpdatesAJob() {
        DynamoDbClient client = mock(DynamoDbClient.class);
        DynamoDbTable<Job> table = mockJobTable();
        DynamoJobRepository repository =
                new DynamoJobRepository(table, client, "jobs");
        Job job = Job.create("job-1", "input.csv", "correlation", null, 6L);
        job.setCreatedAt(null);
        when(table.getItem(any(Consumer.class))).thenReturn(job);
        when(table.updateItem(job)).thenReturn(job);

        assertEquals(job, repository.save(job));
        assertNotNull(job.getCreatedAt());
        assertNotNull(job.getUpdatedAt());
        assertEquals(Optional.of(job), repository.findById("job-1"));
        assertEquals(job, repository.update(job));
        verify(table).putItem(job);
        verify(table).updateItem(job);
    }

    @Test
    void expiredIdempotencyMappingCanBeReplacedAtomically() {
        DynamoDbClient client = mock(DynamoDbClient.class);
        DynamoJobRepository repository = new DynamoJobRepository(
                mockJobTable(),
                client,
                "jobs");
        Job job = Job.create(
                "new-job",
                "sample.txt",
                "correlation",
                "retry-key",
                6);
        job.setExpiresAtEpochSeconds(System.currentTimeMillis() / 1000 + 86_400);

        repository.saveIfIdempotencyKeyAvailable(job);

        ArgumentCaptor<TransactWriteItemsRequest> requestCaptor =
                ArgumentCaptor.forClass(TransactWriteItemsRequest.class);
        verify(client).transactWriteItems(requestCaptor.capture());
        Put mappingPut = requestCaptor.getValue().transactItems().get(0).put();
        assertEquals(
                "attribute_not_exists(PK) OR #expires <= :now",
                mappingPut.conditionExpression());
        assertEquals(
                "expiresAtEpochSeconds",
                mappingPut.expressionAttributeNames().get("#expires"));
        assertTrue(mappingPut.expressionAttributeValues().containsKey(":now"));
    }

    @Test
    void expiredIdempotencyMappingIsNotReturnedAsExisting() {
        DynamoDbClient client = mock(DynamoDbClient.class);
        DynamoDbTable<Job> jobTable = mockJobTable();
        DynamoJobRepository repository = new DynamoJobRepository(
                jobTable,
                client,
                "jobs");
        long expiredAt = System.currentTimeMillis() / 1000 - 1;
        when(client.getItem(any(Consumer.class))).thenReturn(
                GetItemResponse.builder()
                        .item(Map.of(
                                "jobId", AttributeValue.builder().s("old-job").build(),
                                "expiresAtEpochSeconds",
                                AttributeValue.builder().n(Long.toString(expiredAt)).build()))
                        .build());

        assertTrue(repository.findByIdempotencyKey("retry-key").isEmpty());
        verify(jobTable, never()).getItem(any(Consumer.class));
    }

    @Test
    void returnsEmptyWhenIdempotencyMappingDoesNotExist() {
        DynamoDbClient client = mock(DynamoDbClient.class);
        DynamoDbTable<Job> jobTable = mockJobTable();
        when(client.getItem(any(Consumer.class)))
                .thenReturn(GetItemResponse.builder().build());
        DynamoJobRepository repository = new DynamoJobRepository(
                jobTable,
                client,
                "jobs");

        assertTrue(repository.findByIdempotencyKey("retry-key").isEmpty());
        verify(jobTable, never()).getItem(any(Consumer.class));
    }

    @Test
    void returnsLiveIdempotencyMappingAfterLoadingItsJob() {
        DynamoDbClient client = mock(DynamoDbClient.class);
        DynamoDbTable<Job> jobTable = mockJobTable();
        Job job = Job.create("job-1", "input.csv", "correlation", "retry-key", 6L);
        when(client.getItem(any(Consumer.class))).thenReturn(
                GetItemResponse.builder()
                        .item(Map.of(
                                "jobId",
                                AttributeValue.builder().s("job-1").build()))
                        .build());
        when(jobTable.getItem(any(Consumer.class))).thenReturn(job);
        DynamoJobRepository repository = new DynamoJobRepository(
                jobTable,
                client,
                "jobs");

        assertEquals(
                Optional.of(job),
                repository.findByIdempotencyKey("retry-key"));
    }

    @Test
    void reservationRecoveryChecksForInterveningProcessingAttempts() {
        DynamoDbClient client = mock(DynamoDbClient.class);
        DynamoJobRepository repository = new DynamoJobRepository(mockJobTable(), client, "jobs");
        assertTrue(repository.resolveExpiredUpload("job-1", 123, true, 0));
        assertTrue(repository.resolveExpiredUpload("job-1", 123, false, 1));
        ArgumentCaptor<UpdateItemRequest> requests = ArgumentCaptor.forClass(UpdateItemRequest.class);
        verify(client, org.mockito.Mockito.times(2)).updateItem(requests.capture());
        for (var request : requests.getAllValues()) {
            assertEquals("#status = :pending AND #reservation = :deadline AND #attempts = :attempts",
                    request.conditionExpression());
        }
        assertEquals("0", requests.getAllValues().get(0).expressionAttributeValues().get(":attempts").n());
        assertEquals("1", requests.getAllValues().get(1).expressionAttributeValues().get(":attempts").n());
    }

    @Test
    void uploadRollbackRequiresAnUnprocessedPendingJob() {
        DynamoDbClient client = mock(DynamoDbClient.class);
        DynamoJobRepository repository = new DynamoJobRepository(mockJobTable(), client, "jobs");
        assertTrue(repository.failUnprocessedUpload("job-1", "upload failed"));
        ArgumentCaptor<UpdateItemRequest> request = ArgumentCaptor.forClass(UpdateItemRequest.class);
        verify(client).updateItem(request.capture());
        assertEquals("#status = :pending AND #attempts = :zero",
                request.getValue().conditionExpression());

        doThrow(ConditionalCheckFailedException.builder().build())
                .when(client).updateItem(any(UpdateItemRequest.class));
        assertEquals(false, repository.failUnprocessedUpload("job-1", "upload failed"));
    }

    @Test
    void reportsConditionalTimeoutUpdateOutcome() {
        DynamoDbClient client = mock(DynamoDbClient.class);
        DynamoJobRepository repository = new DynamoJobRepository(
                mockJobTable(),
                client,
                "jobs");
        when(client.updateItem(any(UpdateItemRequest.class)))
                .thenReturn(UpdateItemResponse.builder().build());
        assertTrue(repository.failExpiredProcessing("job-1", 10L, 3));

        doThrow(ConditionalCheckFailedException.builder().build())
                .when(client)
                .updateItem(any(UpdateItemRequest.class));
        assertEquals(
                false,
                repository.failExpiredProcessing("job-1", 10L, 3));
    }

    @Test
    void returnsExistingJobWhenIdempotentTransactionIsCancelled() {
        DynamoDbClient client = mock(DynamoDbClient.class);
        DynamoDbTable<Job> jobTable = mockJobTable();
        Job existing = Job.create(
                "existing-job",
                "input.csv",
                "correlation",
                "retry-key",
                6L);
        when(client.getItem(any(Consumer.class))).thenReturn(
                GetItemResponse.builder()
                        .item(Map.of(
                                "jobId",
                                AttributeValue.builder()
                                        .s("existing-job")
                                        .build()))
                        .build());
        when(jobTable.getItem(any(Consumer.class))).thenReturn(existing);
        doThrow(TransactionCanceledException.builder().build())
                .when(client)
                .transactWriteItems(any(TransactWriteItemsRequest.class));
        DynamoJobRepository repository = new DynamoJobRepository(
                jobTable,
                client,
                "jobs");
        Job submitted = Job.create(
                "new-job",
                "input.csv",
                "correlation",
                "retry-key",
                6L);
        submitted.setExpiresAtEpochSeconds(10_000L);

        assertEquals(
                Optional.of(existing),
                repository.saveIfIdempotencyKeyAvailable(submitted));
    }

    @Test
    void rethrowsCancelledTransactionWithoutAnExistingMapping() {
        DynamoDbClient client = mock(DynamoDbClient.class);
        when(client.getItem(any(Consumer.class)))
                .thenReturn(GetItemResponse.builder().build());
        doThrow(TransactionCanceledException.builder().build())
                .when(client)
                .transactWriteItems(any(TransactWriteItemsRequest.class));
        DynamoJobRepository repository = new DynamoJobRepository(
                mockJobTable(),
                client,
                "jobs");
        Job submitted = Job.create(
                "new-job",
                "input.csv",
                "correlation",
                "retry-key",
                6L);
        submitted.setExpiresAtEpochSeconds(10_000L);

        assertThrows(
                TransactionCanceledException.class,
                () -> repository.saveIfIdempotencyKeyAvailable(submitted));
    }

    @SuppressWarnings("unchecked")
    private DynamoDbTable<Job> mockJobTable() {
        return mock(DynamoDbTable.class);
    }
}
