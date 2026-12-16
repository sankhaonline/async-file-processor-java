package com.aig.fileprocessor.repository;

import com.aig.fileprocessor.model.Job;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.Put;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DynamoJobRepositoryTest {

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

    @SuppressWarnings("unchecked")
    private DynamoDbTable<Job> mockJobTable() {
        return mock(DynamoDbTable.class);
    }
}
