package com.aig.fileprocessor.repository;

import com.aig.fileprocessor.model.Job;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClientBuilder;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LambdaDynamoJobRepositoryTest {

    @Test
    void persistsAndLoadsJobsAndRejectsIdempotencyLookup() {
        TestRepository fixture = createRepository();
        Job job = Job.create("job-1", "input.csv", "corr-1", null, 12L);

        assertEquals(job, fixture.repository().save(job));
        assertNotNull(job.getCreatedAt());
        assertNotNull(job.getUpdatedAt());
        verify(fixture.table()).putItem(job);

        when(fixture.table().getItem(any(Consumer.class))).thenReturn(job);
        when(fixture.table().updateItem(job)).thenReturn(job);
        assertEquals(Optional.of(job), fixture.repository().findById("job-1"));
        assertEquals(job, fixture.repository().update(job));
        verify(fixture.table()).updateItem(job);

        assertThrows(
                UnsupportedOperationException.class,
                () -> fixture.repository().findByIdempotencyKey("key"));
    }

    @Test
    void conditionallyMarksPendingJobsAsProcessing() {
        TestRepository fixture = createRepository();
        when(fixture.client().updateItem(any(
                software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest.class)))
                .thenReturn(UpdateItemResponse.builder().build());

        assertEquals(
                true,
                fixture.repository().markProcessingIfPending("job-1"));

        doThrow(ConditionalCheckFailedException.builder().build())
                .when(fixture.client())
                .updateItem(any(
                        software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest.class));
        assertEquals(
                false,
                fixture.repository().markProcessingIfPending("job-2"));
    }

    private static TestRepository createRepository() {
        DynamoDbClient client = mock(DynamoDbClient.class);
        DynamoDbEnhancedClient enhancedClient =
                mock(DynamoDbEnhancedClient.class);
        @SuppressWarnings("unchecked")
        DynamoDbTable<Job> table = mock(DynamoDbTable.class);
        DynamoDbClientBuilder dynamoBuilder =
                mock(DynamoDbClientBuilder.class);
        when(dynamoBuilder.region(any(Region.class))).thenReturn(dynamoBuilder);
        when(dynamoBuilder.credentialsProvider(any(AwsCredentialsProvider.class)))
                .thenReturn(dynamoBuilder);
        when(dynamoBuilder.build()).thenReturn(client);
        when(enhancedClient.table(
                nullable(String.class),
                any(TableSchema.class)))
                .thenReturn(table);

        DynamoDbEnhancedClient.Builder enhancedBuilder =
                mock(DynamoDbEnhancedClient.Builder.class);
        when(enhancedBuilder.dynamoDbClient(client)).thenReturn(enhancedBuilder);
        when(enhancedBuilder.build()).thenReturn(enhancedClient);
        try (var enhanced = mockStatic(DynamoDbEnhancedClient.class);
             var dynamoClient = mockStatic(DynamoDbClient.class)) {
            enhanced.when(DynamoDbEnhancedClient::builder).thenReturn(enhancedBuilder);
            dynamoClient.when(DynamoDbClient::builder).thenReturn(dynamoBuilder);
            return new TestRepository(
                    new LambdaDynamoJobRepository(),
                    client,
                    table);
        }
    }

    private record TestRepository(
            LambdaDynamoJobRepository repository,
            DynamoDbClient client,
            DynamoDbTable<Job> table) {
    }
}
