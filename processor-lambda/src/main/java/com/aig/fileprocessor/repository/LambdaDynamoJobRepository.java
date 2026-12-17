package com.aig.fileprocessor.repository;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

public class LambdaDynamoJobRepository
        implements JobRepository {

    private static final String METADATA_SK =
            "METADATA";

    private final DynamoDbClient dynamoDbClient;
    private final DynamoDbTable<Job> jobTable;
    private final String tableName;

    public LambdaDynamoJobRepository() {

        this.tableName =
                System.getenv("JOBS_TABLE_NAME");

        String region =
                System.getenv()
                        .getOrDefault(
                                "AWS_REGION",
                                "eu-central-1");

        this.dynamoDbClient =
                DynamoDbClient.builder()
                        .region(Region.of(region))
                        .credentialsProvider(
                                DefaultCredentialsProvider.builder().build())
                        .build();

        DynamoDbEnhancedClient enhancedClient =
                DynamoDbEnhancedClient.builder()
                        .dynamoDbClient(dynamoDbClient)
                        .build();

        this.jobTable =
                enhancedClient.table(
                        tableName,
                        TableSchema.fromBean(Job.class));
    }

    @Override
    public Job save(Job job) {

        Instant now = Instant.now();

        if (job.getCreatedAt() == null) {
            job.setCreatedAt(now);
        }

        job.setUpdatedAt(now);

        jobTable.putItem(job);

        return job;
    }

    @Override
    public Optional<Job> findById(
            String jobId) {

        Job job =
                jobTable.getItem(r ->
                        r.key(k ->
                                k.partitionValue(
                                                "JOB#" + jobId)
                                        .sortValue(
                                                METADATA_SK)));

        return Optional.ofNullable(job);
    }

    @Override
    public Optional<Job> findByIdempotencyKey(
            String idempotencyKey) {

        throw new UnsupportedOperationException(
                "findByIdempotencyKey is only supported by the API service");
    }

    @Override
    public Job update(Job job) {

        job.setUpdatedAt(
                Instant.now());

        return jobTable.updateItem(job);
    }

    public boolean markProcessingIfPending(
            String jobId) {

        try {

            dynamoDbClient.updateItem(
                    UpdateItemRequest.builder()
                            .tableName(tableName)
                            .key(
                                    Map.of(
                                            "PK",
                                            AttributeValue.builder()
                                                    .s("JOB#" + jobId)
                                                    .build(),
                                            "SK",
                                            AttributeValue.builder()
                                                    .s(METADATA_SK)
                                                    .build()
                                    )
                            )
                            .updateExpression(
                                    "SET #status = :processing")
                            .conditionExpression(
                                    "#status = :pending")
                            .expressionAttributeNames(
                                    Map.of(
                                            "#status",
                                            "status"
                                    )
                            )
                            .expressionAttributeValues(
                                    Map.of(
                                            ":pending",
                                            AttributeValue.builder()
                                                    .s(JobStatus.PENDING.name())
                                                    .build(),
                                            ":processing",
                                            AttributeValue.builder()
                                                    .s(JobStatus.PROCESSING.name())
                                                    .build()
                                    )
                            )
                            .build()
            );

            return true;

        } catch (ConditionalCheckFailedException ex) {

            return false;
        }
    }
}