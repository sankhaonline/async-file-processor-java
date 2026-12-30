package com.aig.fileprocessor.repository;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.model.ProcessingClaimResult;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

public class DynamoJobRepository
        implements JobRepository {

    private static final String METADATA_SK =
            "METADATA";

    private final DynamoDbClient dynamoDbClient;
    private final DynamoDbTable<Job> jobTable;
    private final String tableName;

    public DynamoJobRepository() {

        this.tableName =
                System.getenv("JOBS_TABLE_NAME");

        String region =
                System.getenv()
                        .getOrDefault(
                                "AWS_REGION",
                                "eu-central-1");

        var builder = DynamoDbClient.builder()
                .region(Region.of(region))
                .credentialsProvider(
                        DefaultCredentialsProvider.builder().build());
        String endpoint = System.getenv("DYNAMODB_ENDPOINT");
        if (endpoint != null && !endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint));
        }
        this.dynamoDbClient = builder.build();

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
                                                METADATA_SK))
                                .consistentRead(true));

        return Optional.ofNullable(job);
    }

    /**
     * Required because the method exists
     * in the shared JobRepository contract,
     * but Lambda never uses it.
     */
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

    /**
     * Lambda-specific idempotency helper.
     * Not part of JobRepository.
     */
    public ProcessingClaimResult claimForProcessing(
            String jobId,
            int maximumAttempts,
            long leaseSeconds,
            String claimToken) {

        long now = Instant.now().getEpochSecond();
        long leaseUntil = now + leaseSeconds;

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
                                    "SET #status = :processing, #lease = :leaseUntil, #claimToken = :claimToken, #updatedAt = :updatedAt ADD #attempts :one")
                            .conditionExpression(
                                    "(#status = :pending OR (#status = :processing AND (attribute_not_exists(#lease) OR #lease <= :now))) AND (attribute_not_exists(#attempts) OR #attempts < :maximumAttempts)")
                            .expressionAttributeNames(
                                    Map.of(
                                            "#status", "status",
                                            "#lease", "processingLeaseUntilEpochSeconds",
                                            "#claimToken", "processingClaimToken",
                                            "#attempts", "retryCount",
                                            "#updatedAt", "updatedAt"
                                    )
                            )
                            .expressionAttributeValues(
                                    Map.of(
                                            ":pending", stringValue(JobStatus.PENDING.name()),
                                            ":processing", stringValue(JobStatus.PROCESSING.name()),
                                            ":leaseUntil", numberValue(leaseUntil),
                                            ":now", numberValue(now),
                                            ":maximumAttempts", numberValue(maximumAttempts),
                                            ":one", numberValue(1),
                                            ":claimToken", stringValue(claimToken),
                                            ":updatedAt", stringValue(Instant.ofEpochSecond(now).toString())
                                    )
                            )
                            .build()
            );

            return ProcessingClaimResult.CLAIMED;

        } catch (ConditionalCheckFailedException ex) {

            Job job = findById(jobId)
                    .orElseThrow(() ->
                            new IllegalArgumentException("Job not found: " + jobId));
            if (job.getStatus() == JobStatus.PROCESSING &&
                    job.getProcessingLeaseUntilEpochSeconds() != null &&
                    job.getProcessingLeaseUntilEpochSeconds() > now) {
                return ProcessingClaimResult.IN_PROGRESS;
            }
            if (job.getStatus() == JobStatus.PROCESSING ||
                    job.getStatus() == JobStatus.PENDING) {
                if (failExpiredProcessing(jobId, now, maximumAttempts)) {
                    return ProcessingClaimResult.TERMINAL;
                }
                return ProcessingClaimResult.IN_PROGRESS;
            }
            return ProcessingClaimResult.TERMINAL;
        }
    }

    public void completeProcessing(String jobId, String claimToken, String resultJson) {
        dynamoDbClient.updateItem(UpdateItemRequest.builder()
                .tableName(tableName)
                .key(jobKey(jobId))
                .conditionExpression("#status = :processing AND #claimToken = :claimToken")
                .updateExpression("SET #status = :done, #result = :result, #updatedAt = :updatedAt REMOVE #error, #lease, #claimToken")
                .expressionAttributeNames(Map.of(
                        "#status", "status",
                        "#claimToken", "processingClaimToken",
                        "#result", "resultJson",
                        "#error", "errorMessage",
                        "#lease", "processingLeaseUntilEpochSeconds",
                        "#updatedAt", "updatedAt"))
                .expressionAttributeValues(Map.of(
                        ":processing", stringValue(JobStatus.PROCESSING.name()),
                        ":done", stringValue(JobStatus.DONE.name()),
                        ":claimToken", stringValue(claimToken),
                        ":result", stringValue(resultJson),
                        ":updatedAt", stringValue(Instant.now().toString())))
                .build());
    }

    public void failProcessing(
            String jobId, String claimToken, JobStatus status, String errorMessage) {
        dynamoDbClient.updateItem(UpdateItemRequest.builder()
                .tableName(tableName)
                .key(jobKey(jobId))
                .conditionExpression("#status = :processing AND #claimToken = :claimToken")
                .updateExpression("SET #status = :status, #error = :error, #updatedAt = :updatedAt REMOVE #lease, #claimToken")
                .expressionAttributeNames(Map.of(
                        "#status", "status",
                        "#claimToken", "processingClaimToken",
                        "#error", "errorMessage",
                        "#lease", "processingLeaseUntilEpochSeconds",
                        "#updatedAt", "updatedAt"))
                .expressionAttributeValues(Map.of(
                        ":processing", stringValue(JobStatus.PROCESSING.name()),
                        ":status", stringValue(status.name()),
                        ":claimToken", stringValue(claimToken),
                        ":error", stringValue(errorMessage),
                        ":updatedAt", stringValue(Instant.now().toString())))
                .build());
    }

    @Override
    public boolean failExpiredProcessing(
            String jobId,
            long nowEpochSeconds,
            int maximumAttempts) {

        try {
            dynamoDbClient.updateItem(UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(jobKey(jobId))
                    .updateExpression(
                            "SET #status = :failed, #errorMessage = :message, #updatedAt = :updatedAt REMOVE #lease, #claimToken")
                    .conditionExpression(
                            "((#status = :processing AND (attribute_not_exists(#lease) OR #lease <= :now)) OR #status = :pending) AND #attempts >= :maximumAttempts")
                    .expressionAttributeNames(Map.of(
                            "#status", "status",
                            "#errorMessage", "errorMessage",
                            "#updatedAt", "updatedAt",
                            "#lease", "processingLeaseUntilEpochSeconds",
                            "#claimToken", "processingClaimToken",
                            "#attempts", "retryCount"))
                    .expressionAttributeValues(Map.of(
                            ":failed", stringValue(JobStatus.FAILED.name()),
                            ":processing", stringValue(JobStatus.PROCESSING.name()),
                            ":pending", stringValue(JobStatus.PENDING.name()),
                            ":message", stringValue("Processing attempts exhausted after a timeout"),
                            ":now", numberValue(nowEpochSeconds),
                            ":maximumAttempts", numberValue(maximumAttempts),
                            ":updatedAt", stringValue(Instant.now().toString())))
                    .build());
            return true;
        } catch (ConditionalCheckFailedException ex) {
            return false;
        }
    }

    public boolean markFailedAfterRetries(
            String jobId,
            String errorMessage,
            long nowEpochSeconds) {

        try {
            dynamoDbClient.updateItem(UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(jobKey(jobId))
                    .updateExpression(
                            "SET #status = :failed, #errorMessage = :message, #updatedAt = :updatedAt REMOVE #lease, #claimToken")
                    .conditionExpression(
                            "#status = :pending OR (#status = :processing AND (attribute_not_exists(#lease) OR #lease <= :now))")
                    .expressionAttributeNames(Map.of(
                            "#status", "status",
                            "#errorMessage", "errorMessage",
                            "#updatedAt", "updatedAt",
                            "#lease", "processingLeaseUntilEpochSeconds",
                            "#claimToken", "processingClaimToken"))
                    .expressionAttributeValues(Map.of(
                            ":failed", stringValue(JobStatus.FAILED.name()),
                            ":pending", stringValue(JobStatus.PENDING.name()),
                            ":processing", stringValue(JobStatus.PROCESSING.name()),
                            ":now", numberValue(nowEpochSeconds),
                            ":message", stringValue(errorMessage),
                            ":updatedAt", stringValue(Instant.now().toString())))
                    .build());
            return true;
        } catch (ConditionalCheckFailedException ex) {
            return false;
        }
    }

    private static Map<String, AttributeValue> jobKey(String jobId) {
        return Map.of(
                "PK", stringValue("JOB#" + jobId),
                "SK", stringValue(METADATA_SK));
    }

    private static AttributeValue stringValue(String value) {
        return AttributeValue.builder().s(value).build();
    }

    private static AttributeValue numberValue(long value) {
        return AttributeValue.builder().n(Long.toString(value)).build();
    }
}