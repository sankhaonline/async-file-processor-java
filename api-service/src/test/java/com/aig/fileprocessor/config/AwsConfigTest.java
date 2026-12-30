package com.aig.fileprocessor.config;

import com.aig.fileprocessor.model.Job;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.s3.S3Client;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AwsConfigTest {

    @Test
    void buildsAwsClientsWithAndWithoutLocalEndpoints() throws Exception {
        AwsConfig localConfig = configured(
                "http://localhost:4566",
                "http://localhost:4566");
        try (S3Client s3Client = localConfig.s3Client();
             DynamoDbClient dynamoDbClient = localConfig.dynamoDbClient()) {
            assertNotNull(s3Client);
            assertNotNull(dynamoDbClient);
        }

        AwsConfig awsConfig = configured("", "");
        try (S3Client s3Client = awsConfig.s3Client();
             DynamoDbClient dynamoDbClient = awsConfig.dynamoDbClient()) {
            assertNotNull(s3Client);
            assertNotNull(dynamoDbClient);
        }
    }

    @Test
    void createsEnhancedClientAndJobTableFromInjectedDependencies() throws Exception {
        AwsConfig config = new AwsConfig();
        DynamoDbClient dynamoDbClient = mock(DynamoDbClient.class);
        DynamoDbEnhancedClient enhancedClient =
                mock(DynamoDbEnhancedClient.class);
        @SuppressWarnings("unchecked")
        DynamoDbTable<Job> table = mock(DynamoDbTable.class);
        setField(config, "jobsTableName", "jobs");
        when(enhancedClient.table(eq("jobs"), any(TableSchema.class)))
                .thenReturn(table);

        DynamoDbEnhancedClient actualEnhancedClient =
                config.dynamoDbEnhancedClient(dynamoDbClient);
        DynamoDbTable<Job> actualTable =
                config.jobTable(enhancedClient);

        org.junit.jupiter.api.Assertions.assertNotNull(actualEnhancedClient);
        assertSame(table, actualTable);
        verify(enhancedClient).table(eq("jobs"), any(TableSchema.class));
    }

    private static AwsConfig configured(
            String s3Endpoint,
            String dynamoDbEndpoint) throws Exception {
        AwsConfig config = new AwsConfig();
        setField(config, "region", "eu-central-1");
        setField(config, "s3Endpoint", s3Endpoint);
        setField(config, "dynamoDbEndpoint", dynamoDbEndpoint);
        setField(config, "jobsTableName", "jobs");
        return config;
    }

    private static void setField(
            Object target,
            String name,
            Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
