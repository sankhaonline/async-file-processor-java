package com.aig.fileprocessor.lambda;

import com.amazonaws.services.lambda.runtime.events.S3Event;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import com.sun.net.httpserver.HttpExchange;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.BlockingQueue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LocalS3EventServerTest {

    @AfterEach
    void clearQueuedEvents() throws Exception {
        eventQueue().clear();
    }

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

    @Test
    void supportsLowerCaseRecordsAndValidatesOptionalObjectSize() throws Exception {
        var event = LocalS3EventServer.parseEvent("""
                {"records":[{"awsRegion":"eu-central-1","eventName":"ObjectCreated:Put",
                  "s3":{"bucket":{"name":"uploads"},"object":{"key":"job/file.csv","size":12}}}]}
                """);

        assertEquals(
                12L,
                event.getRecords().getFirst()
                        .getS3().getObject().getSize().longValue());
        assertEquals(
                "job/file.csv",
                event.getRecords().getFirst().getS3().getObject().getKey());
        assertEquals(
                0,
                LocalS3EventServer.parseEvent("{\"Records\":[]}").getRecords().size());
    }

    @Test
    void rejectsMalformedRecordsMissingFieldsAndNonIntegerSizes() {
        assertThrows(
                java.io.IOException.class,
                () -> LocalS3EventServer.parseEvent("{\"Records\":{}}"));
        assertThrows(
                java.io.IOException.class,
                () -> LocalS3EventServer.parseEvent(
                        "{\"Records\":[{\"s3\":{\"bucket\":{\"name\":\"b\"},"
                                + "\"object\":{\"key\":\" \"}}}]}"));
        assertThrows(
                java.io.IOException.class,
                () -> LocalS3EventServer.parseEvent(
                        "{\"Records\":[{\"s3\":{\"bucket\":{\"name\":\"b\"},"
                                + "\"object\":{\"key\":\"job/file\",\"size\":1.5}}}]}"));
    }

    @Test
    void returnsHttpStatusesForMethodAndEventValidation() throws Exception {
        HttpExchange get = mock(HttpExchange.class);
        when(get.getRequestMethod()).thenReturn("GET");
        invokeHandleEvent(get);
        verify(get).sendResponseHeaders(405, -1);

        HttpExchange invalid = postExchange("{bad json");
        invokeHandleEvent(invalid);
        verify(invalid).sendResponseHeaders(400, -1);

        HttpExchange empty = postExchange("{\"Records\":[]}");
        invokeHandleEvent(empty);
        verify(empty).sendResponseHeaders(400, -1);

        HttpExchange valid = postExchange(validEventJson());
        invokeHandleEvent(valid);
        verify(valid).sendResponseHeaders(202, -1);
    }

    @Test
    void returns413ForOversizedBodyAnd503WhenQueueIsFull() throws Exception {
        HttpExchange oversized = postExchange("x".repeat(
                LocalS3EventServer.MAXIMUM_REQUEST_BODY_BYTES + 1));
        invokeHandleEvent(oversized);
        verify(oversized).sendResponseHeaders(413, -1);

        S3Event validEvent =
                LocalS3EventServer.parseEvent(validEventJson());
        while (eventQueue().offer(validEvent)) {
        }
        HttpExchange full = postExchange(validEventJson());
        invokeHandleEvent(full);
        verify(full).sendResponseHeaders(503, -1);
    }

    @Test
    void readsRequestBodyWithinTheConfiguredLimit() throws Exception {
        assertEquals(
                "body",
                LocalS3EventServer.readRequestBody(
                        new ByteArrayInputStream(
                                "body".getBytes(StandardCharsets.UTF_8))));
    }

    private static HttpExchange postExchange(String body) throws Exception {
        HttpExchange exchange = mock(HttpExchange.class);
        when(exchange.getRequestMethod()).thenReturn("POST");
        InputStream requestBody = new ByteArrayInputStream(
                body.getBytes(StandardCharsets.UTF_8));
        when(exchange.getRequestBody()).thenReturn(requestBody);
        return exchange;
    }

    private static void invokeHandleEvent(HttpExchange exchange)
            throws Exception {
        Method method = LocalS3EventServer.class.getDeclaredMethod(
                "handleEvent",
                HttpExchange.class,
                FileProcessingLambda.class);
        method.setAccessible(true);
        method.invoke(null, exchange, mock(FileProcessingLambda.class));
    }

    @SuppressWarnings("unchecked")
    private static BlockingQueue<S3Event> eventQueue() throws Exception {
        var field = LocalS3EventServer.class.getDeclaredField("EVENT_QUEUE");
        field.setAccessible(true);
        return (BlockingQueue<S3Event>) field.get(null);
    }

    private static String validEventJson() {
        return """
                {"Records":[{"s3":{"bucket":{"name":"uploads"},
                  "object":{"key":"job-1/input.csv"}}}]}
                """;
    }
}
