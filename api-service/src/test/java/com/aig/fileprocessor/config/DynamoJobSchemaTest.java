package com.aig.fileprocessor.config;

import com.aig.fileprocessor.model.Job;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class DynamoJobSchemaTest {

    @Test
    void mapsJobKeysToTheTableKeyAttributeNames() {
        var job = Job.create(
                "job-123",
                "sample.csv",
                "correlation-123",
                null,
                12);
        job.setExpiresAtEpochSeconds(1_800_000_000L);

        var attributes = TableSchema.fromBean(Job.class)
                .itemToMap(job, true);

        assertEquals("JOB#job-123", attributes.get("PK").s());
        assertEquals("METADATA", attributes.get("SK").s());
        assertEquals(
                "1800000000",
                attributes.get("expiresAtEpochSeconds").n());
        assertFalse(attributes.containsKey("pk"));
        assertFalse(attributes.containsKey("sk"));
    }
}
