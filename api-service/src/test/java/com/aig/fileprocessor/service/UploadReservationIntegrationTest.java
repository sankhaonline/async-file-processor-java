package com.aig.fileprocessor.service;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.repository.DynamoJobRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "UPLOAD_INTEGRATION_TEST", matches = "true")
class UploadReservationIntegrationTest {
    @Test
    void reconcilesS3AndFencesConcurrentProcessing() {
        URI dynamoEndpoint = localEndpoint("DYNAMODB_ENDPOINT");
        URI s3Endpoint = localEndpoint("S3_ENDPOINT");
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"));
        String suffix = UUID.randomUUID().toString();
        String tableName = "fp-test-" + suffix;
        String bucketName = "fp-test-" + suffix;
        try (DynamoDbClient dynamo = DynamoDbClient.builder()
                .region(Region.EU_CENTRAL_1).endpointOverride(dynamoEndpoint)
                .credentialsProvider(credentials).build();
             S3Client s3 = S3Client.builder()
                     .region(Region.EU_CENTRAL_1).endpointOverride(s3Endpoint)
                     .forcePathStyle(true).credentialsProvider(credentials).build()) {
            dynamo.createTable(request -> request.tableName(tableName)
                    .attributeDefinitions(
                            AttributeDefinition.builder().attributeName("PK").attributeType("S").build(),
                            AttributeDefinition.builder().attributeName("SK").attributeType("S").build())
                    .keySchema(
                            KeySchemaElement.builder().attributeName("PK").keyType("HASH").build(),
                            KeySchemaElement.builder().attributeName("SK").keyType("RANGE").build())
                    .billingMode("PAY_PER_REQUEST"));
            boolean bucketCreated = false;
            try {
                s3.createBucket(CreateBucketRequest.builder().bucket(bucketName).build());
                bucketCreated = true;
                var table = DynamoDbEnhancedClient.builder().dynamoDbClient(dynamo).build()
                        .table(tableName, TableSchema.fromBean(Job.class));
                var repository = new DynamoJobRepository(table, dynamo, tableName);
                var service = new JobServiceImpl(repository, 2, s3, bucketName, "");
                long deadline = Instant.now().getEpochSecond() - 1;
                Job missing = reserved("missing", deadline);
                repository.save(missing);
                assertEquals(JobStatus.FAILED, service.getJob("missing").status());

                Job present = reserved("present", deadline);
                repository.save(present);
                s3.putObject(PutObjectRequest.builder().bucket(bucketName)
                        .key("present/input.txt").build(), RequestBody.fromString("test"));
                assertEquals(JobStatus.PENDING, service.getJob("present").status());
                assertNull(repository.findById("present").orElseThrow().getUploadReservationUntilEpochSeconds());

                Job retry = reserved("retry", deadline);
                retry.setRetryCount(1);
                repository.save(retry);
                assertFalse(repository.resolveExpiredUpload("retry", deadline, true, 0));
                assertEquals(JobStatus.PENDING, repository.findById("retry").orElseThrow().getStatus());
            } finally {
                try {
                    if (bucketCreated) {
                        s3.deleteObject(DeleteObjectRequest.builder().bucket(bucketName).key("present/input.txt").build());
                        s3.deleteBucket(DeleteBucketRequest.builder().bucket(bucketName).build());
                    }
                } finally {
                    dynamo.deleteTable(request -> request.tableName(tableName));
                }
            }
        }
    }

    private static Job reserved(String id, long deadline) {
        Job job = Job.create(id, "input.txt", "integration", null, 4);
        job.setUploadReservationUntilEpochSeconds(deadline);
        return job;
    }

    private static URI localEndpoint(String name) {
        URI endpoint = URI.create(System.getenv(name));
        if (!"127.0.0.1".equals(endpoint.getHost()) && !"localhost".equals(endpoint.getHost())) {
            throw new IllegalArgumentException(name + " must point to a local emulator");
        }
        return endpoint;
    }
}
