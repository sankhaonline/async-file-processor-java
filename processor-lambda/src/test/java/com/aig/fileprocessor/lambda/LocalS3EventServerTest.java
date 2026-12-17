package com.aig.fileprocessor.lambda;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LocalS3EventServerTest {

    @Test
    void parsesUploadEventWithBucketAndEncodedKey() throws Exception {
        String eventJson = """
                {
                  "Records": [{
                    "eventVersion": "2.1",
                    "eventSource": "aws:s3",
                    "awsRegion": "eu-central-1",
                    "eventTime": "2026-12-08T16:00:00Z",
                    "eventName": "ObjectCreated:Put",
                    "s3": {
                      "s3SchemaVersion": "1.0",
                      "bucket": {
                        "name": "async-file-processor-local",
                        "arn": "arn:aws:s3:::async-file-processor-local"
                      },
                      "object": {
                        "key": "job-id%2Fexample.txt"
                      }
                    }
                  }]
                }
                """;

        var event = LocalS3EventServer.parseEvent(eventJson);

        assertEquals(1, event.getRecords().size());
        assertEquals(
                "async-file-processor-local",
                event.getRecords().getFirst().getS3().getBucket().getName());
        assertEquals(
                "ObjectCreated:Put",
                event.getRecords().getFirst().getEventName());
        assertEquals(
                "job-id%2Fexample.txt",
                event.getRecords().getFirst().getS3().getObject().getKey());
    }

    @Test
    void rejectsRequestBodiesOverTheSizeLimit() {
        byte[] body = new byte[
                LocalS3EventServer.MAXIMUM_REQUEST_BODY_BYTES + 1];

        assertThrows(
                LocalS3EventServer.RequestTooLargeException.class,
                () -> LocalS3EventServer.readRequestBody(
                        new ByteArrayInputStream(body)));
    }

    @Test
    void rejectsEventsWithTooManyRecords() {
        String record = """
                {"s3":{"bucket":{"name":"bucket"},"object":{"key":"job/file"}}}
                """.trim();
        String records = String.join(
                ",",
                Collections.nCopies(
                        LocalS3EventServer.MAXIMUM_EVENT_RECORDS + 1,
                        record));

        assertThrows(
                LocalS3EventServer.RequestTooLargeException.class,
                () -> LocalS3EventServer.parseEvent(
                        "{\"Records\":[" + records + "]}"));
    }
}
