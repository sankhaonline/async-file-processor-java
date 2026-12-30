package com.aig.fileprocessor.repository;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.model.ProcessingClaimResult;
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

import java.net.URI;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DynamoJobRepositoryTest {

    @Test
    void savesFindsAndUpdatesJobsAndRejectsUnsupportedIdempotencyLookup() {
        TestRepository fixture = createRepository();
        Job job = Job.create("job-1", "input.csv", "corr-1", null, 10L);
        job.setCreatedAt(null);

        assertEquals(job, fixture.repository().save(job));
        Instant createdAt = job.getCreatedAt();
        assertNotNull(createdAt);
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
    void claimsPendingJobAndReportsActiveOrTerminalClaims() {
        TestRepository fixture = createRepository();
        when(fixture.client().updateItem(any(
                software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest.class)))
                .thenReturn(UpdateItemResponse.builder().build());
        assertEquals(
                ProcessingClaimResult.CLAIMED,
                fixture.repository().claimForProcessing("job-1", 3, 70L, "token"));

        doThrow(ConditionalCheckFailedException.builder().build())
                .when(fixture.client())
                .updateItem(any(
                        software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest.class));
        Job active = job(JobStatus.PROCESSING);
        active.setProcessingLeaseUntilEpochSeconds(
                Instant.now().getEpochSecond() + 100);
        when(fixture.table().getItem(any(Consumer.class))).thenReturn(active);
        assertEquals(
                ProcessingClaimResult.IN_PROGRESS,
                fixture.repository().claimForProcessing("job-2", 3, 70L, "token"));

        when(fixture.table().getItem(any(Consumer.class)))
                .thenReturn(job(JobStatus.DONE));
        assertEquals(
                ProcessingClaimResult.TERMINAL,
                fixture.repository().claimForProcessing("job-3", 3, 70L, "token"));
    }

    @Test
    void expiredClaimIsFinalizedOrReportedInProgress() {
        TestRepository fixture = createRepository();
        doThrow(ConditionalCheckFailedException.builder().build())
                .doReturn(UpdateItemResponse.builder().build())
                .when(fixture.client())
                .updateItem(any(
                        software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest.class));
        when(fixture.table().getItem(any(Consumer.class)))
                .thenReturn(job(JobStatus.PENDING));

        assertEquals(
                ProcessingClaimResult.TERMINAL,
                fixture.repository().claimForProcessing("job-4", 3, 70L, "token"));

        doThrow(ConditionalCheckFailedException.builder().build())
                .when(fixture.client())
                .updateItem(any(
                        software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest.class));
        assertEquals(
                ProcessingClaimResult.IN_PROGRESS,
                fixture.repository().claimForProcessing("job-5", 3, 70L, "token"));
    }

    @Test
    void returnsFalseWhenTheJobCannotBeLoadedOrConditionalUpdatesFail() {
        TestRepository fixture = createRepository();
        doThrow(ConditionalCheckFailedException.builder().build())
                .when(fixture.client())
                .updateItem(any(
                        software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest.class));
        when(fixture.table().getItem(any(Consumer.class))).thenReturn(null);

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.repository().claimForProcessing("missing", 3, 70L, "token"));
        assertFalse(
                fixture.repository().failExpiredProcessing("job-1", 10L, 3));
        assertFalse(
                fixture.repository().markFailedAfterRetries(
                        "job-1",
                        "failure",
                        10L));
    }

    @Test
    void rejectsCompletionAndFailureFromAStaleClaim() {
        TestRepository fixture = createRepository();
        doThrow(ConditionalCheckFailedException.builder().build())
                .when(fixture.client())
                .updateItem(any(
                        software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest.class));

        assertThrows(ConditionalCheckFailedException.class,
                () -> fixture.repository().completeProcessing("job-1", "stale", "{}"));
        assertThrows(ConditionalCheckFailedException.class,
                () -> fixture.repository().failProcessing("job-1", "stale", JobStatus.PENDING, "late"));
        var requests = org.mockito.ArgumentCaptor.forClass(
                software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest.class);
        verify(fixture.client(), org.mockito.Mockito.times(2)).updateItem(requests.capture());
        for (var request : requests.getAllValues()) {
            assertEquals("#status = :processing AND #claimToken = :claimToken",
                    request.conditionExpression());
            assertEquals("stale", request.expressionAttributeValues().get(":claimToken").s());
        }
    }

    @Test
    void marksExpiredAndFailedJobsWhenConditionalUpdatesSucceed() {
        TestRepository fixture = createRepository();
        when(fixture.client().updateItem(any(
                software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest.class)))
                .thenReturn(UpdateItemResponse.builder().build());

        org.junit.jupiter.api.Assertions.assertTrue(
                fixture.repository().failExpiredProcessing("job-1", 10L, 3));
        org.junit.jupiter.api.Assertions.assertTrue(
                fixture.repository().markFailedAfterRetries(
                        "job-1",
                        "retries exhausted",
                        10L));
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
        when(dynamoBuilder.endpointOverride(any(URI.class)))
                .thenReturn(dynamoBuilder);
        when(dynamoBuilder.build()).thenReturn(client);
        when(enhancedClient.table(nullable(String.class), any(TableSchema.class)))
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
                    new DynamoJobRepository(),
                    client,
                    table);
        }
    }

    private static Job job(JobStatus status) {
        Job job = new Job();
        job.setJobId("job");
        job.setStatus(status);
        return job;
    }

    private record TestRepository(
            DynamoJobRepository repository,
            DynamoDbClient client,
            DynamoDbTable<Job> table) {
    }
}
