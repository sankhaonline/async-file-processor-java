package com.aig.fileprocessor.repository;

import com.aig.fileprocessor.model.Job;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.Put;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

@Repository
public class DynamoJobRepository implements JobRepository {

    private static final String METADATA_SK =
            "METADATA";

    private final DynamoDbTable<Job> jobTable;
    private final DynamoDbClient dynamoDbClient;
    private final String tableName;

    public DynamoJobRepository(
            DynamoDbTable<Job> jobTable,
            DynamoDbClient dynamoDbClient,
            @org.springframework.beans.factory.annotation.Value("${app.dynamodb.table-name}") String tableName) {

        this.jobTable = jobTable;
        this.dynamoDbClient = dynamoDbClient;
        this.tableName = tableName;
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

    @Override
    public Job update(Job job) {

        job.setUpdatedAt(
                Instant.now());

        return jobTable.updateItem(job);
    }

    @Override
    public boolean failExpiredProcessing(
            String jobId,
            long nowEpochSeconds,
            int maximumAttempts) {

        try {
            dynamoDbClient.updateItem(UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(Map.of(
                            "PK", stringAttribute("JOB#" + jobId),
                            "SK", stringAttribute(METADATA_SK)))
                    .updateExpression(
                            "SET #status = :failed, #errorMessage = :message, #updatedAt = :updatedAt REMOVE #lease")
                    .conditionExpression(
                            "#status = :processing AND (attribute_not_exists(#lease) OR #lease <= :now) AND #attempts >= :maximumAttempts")
                    .expressionAttributeNames(Map.of(
                            "#status", "status",
                            "#errorMessage", "errorMessage",
                            "#updatedAt", "updatedAt",
                            "#lease", "processingLeaseUntilEpochSeconds",
                            "#attempts", "retryCount"))
                    .expressionAttributeValues(Map.of(
                            ":failed", stringAttribute("FAILED"),
                            ":processing", stringAttribute("PROCESSING"),
                            ":message", stringAttribute("Processing attempts exhausted after a timeout"),
                            ":now", numberAttribute(nowEpochSeconds),
                            ":maximumAttempts", numberAttribute(maximumAttempts),
                            ":updatedAt", stringAttribute(Instant.now().toString())))
                    .build());
            return true;
        } catch (ConditionalCheckFailedException ex) {
            return false;
        }
    }

    @Override
    public Optional<Job> findByIdempotencyKey(
            String idempotencyKey) {

        return findExistingForIdempotencyKey(idempotencyKey);
    }

    @Override
    public Optional<Job> saveIfIdempotencyKeyAvailable(Job job) {
        Instant now = Instant.now();
        if (job.getCreatedAt() == null) {
            job.setCreatedAt(now);
        }
        job.setUpdatedAt(now);

        String mappingPk = idempotencyPartitionKey(job.getIdempotencyKey());
        Map<String, AttributeValue> mappingItem = Map.of(
                "PK", stringAttribute(mappingPk),
                "SK", stringAttribute(METADATA_SK),
                "jobId", stringAttribute(job.getJobId()),
                "expiresAtEpochSeconds", numberAttribute(
                        job.getExpiresAtEpochSeconds()));
        Map<String, AttributeValue> jobItem =
                TableSchema.fromBean(Job.class).itemToMap(job, true);

        try {
            dynamoDbClient.transactWriteItems(
                    TransactWriteItemsRequest.builder()
                            .transactItems(
                                    TransactWriteItem.builder()
                                            .put(Put.builder()
                                                    .tableName(tableName)
                                                    .item(mappingItem)
                                                    .conditionExpression(
                                                            "attribute_not_exists(PK) OR #expires <= :now")
                                                    .expressionAttributeNames(Map.of(
                                                            "#expires", "expiresAtEpochSeconds"))
                                                    .expressionAttributeValues(Map.of(
                                                            ":now", numberAttribute(now.getEpochSecond())))
                                                    .build())
                                            .build(),
                                    TransactWriteItem.builder()
                                            .put(Put.builder()
                                                    .tableName(tableName)
                                                    .item(jobItem)
                                                    .conditionExpression("attribute_not_exists(PK)")
                                                    .build())
                                            .build())
                            .build());
            return Optional.empty();
        } catch (TransactionCanceledException exception) {
            Optional<Job> existing = findExistingForIdempotencyKey(
                    job.getIdempotencyKey());
            if (existing.isPresent()) {
                return existing;
            }
            throw exception;
        }
    }

    private Optional<Job> findExistingForIdempotencyKey(String idempotencyKey) {
        var mapping = dynamoDbClient.getItem(request -> request
                .tableName(tableName)
                .consistentRead(true)
                .key(Map.of(
                        "PK", stringAttribute(idempotencyPartitionKey(idempotencyKey)),
                        "SK", stringAttribute(METADATA_SK))));

        if (!mapping.hasItem()) {
            return Optional.empty();
        }
        AttributeValue expiresAt =
                mapping.item().get("expiresAtEpochSeconds");
        if (expiresAt != null &&
                expiresAt.n() != null &&
                Long.parseLong(expiresAt.n()) <= Instant.now().getEpochSecond()) {
            return Optional.empty();
        }
        return findById(mapping.item().get("jobId").s());
    }

    private static AttributeValue stringAttribute(String value) {
        return AttributeValue.builder().s(value).build();
    }

    private static AttributeValue numberAttribute(long value) {
        return AttributeValue.builder().n(Long.toString(value)).build();
    }

    private static String idempotencyPartitionKey(String idempotencyKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(idempotencyKey.getBytes(StandardCharsets.UTF_8));
            return "IDEMPOTENCY#" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
