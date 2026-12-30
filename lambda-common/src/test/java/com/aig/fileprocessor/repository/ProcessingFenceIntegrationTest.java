package com.aig.fileprocessor.repository;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.model.ProcessingClaimResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;

import java.net.URI;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@EnabledIfEnvironmentVariable(named = "UPLOAD_INTEGRATION_TEST", matches = "true")
class ProcessingFenceIntegrationTest {
    @Test
    void staleWorkerCannotCompleteOrFailAReclaimedJob() {
        URI endpoint = URI.create(System.getenv("DYNAMODB_ENDPOINT"));
        if (!"127.0.0.1".equals(endpoint.getHost()) && !"localhost".equals(endpoint.getHost())) {
            throw new IllegalArgumentException("DYNAMODB_ENDPOINT must point to a local emulator");
        }
        String table = System.getenv("JOBS_TABLE_NAME");
        try (DynamoDbClient dynamo = DynamoDbClient.builder()
                .region(Region.EU_CENTRAL_1).endpointOverride(endpoint)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .build()) {
            dynamo.createTable(request -> request.tableName(table)
                    .attributeDefinitions(
                            AttributeDefinition.builder().attributeName("PK").attributeType("S").build(),
                            AttributeDefinition.builder().attributeName("SK").attributeType("S").build())
                    .keySchema(
                            KeySchemaElement.builder().attributeName("PK").keyType("HASH").build(),
                            KeySchemaElement.builder().attributeName("SK").keyType("RANGE").build())
                    .billingMode("PAY_PER_REQUEST"));
            try {
                DynamoJobRepository repository = new DynamoJobRepository();
                repository.save(Job.create("job", "input.txt", "integration", null, 4));
                assertEquals(ProcessingClaimResult.CLAIMED,
                        repository.claimForProcessing("job", 3, 70, "old"));
                dynamo.updateItem(request -> request.tableName(table)
                        .key(Map.of("PK", AttributeValue.builder().s("JOB#job").build(),
                                "SK", AttributeValue.builder().s("METADATA").build()))
                        .updateExpression("SET #lease = :expired")
                        .expressionAttributeNames(Map.of("#lease", "processingLeaseUntilEpochSeconds"))
                        .expressionAttributeValues(Map.of(":expired", AttributeValue.builder().n("0").build())));
                assertEquals(ProcessingClaimResult.CLAIMED,
                        repository.claimForProcessing("job", 3, 70, "new"));
                assertThrows(ConditionalCheckFailedException.class,
                        () -> repository.completeProcessing("job", "old", "{}"));
                assertThrows(ConditionalCheckFailedException.class,
                        () -> repository.failProcessing("job", "old", JobStatus.PENDING, "late"));
                repository.completeProcessing("job", "new", "{}");
                assertEquals(JobStatus.DONE, repository.findById("job").orElseThrow().getStatus());
            } finally {
                dynamo.deleteTable(request -> request.tableName(table));
            }
        }
    }
}
