package com.aig.fileprocessor.lambda;

import com.amazonaws.services.lambda.runtime.events.S3Event;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

public final class LocalS3EventServer {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(LocalS3EventServer.class);

    private static final ObjectMapper OBJECT_MAPPER =
            new ObjectMapper();

    static final int MAXIMUM_REQUEST_BODY_BYTES = 1_048_576;
    static final int MAXIMUM_EVENT_RECORDS = 100;

    private static final BlockingQueue<S3Event> EVENT_QUEUE =
            new ArrayBlockingQueue<>(100);

    private static final int MAXIMUM_ATTEMPTS = Integer.parseInt(
            System.getenv().getOrDefault("MAXIMUM_RETRIES", "2")) + 1;

    private LocalS3EventServer() {
    }

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv()
                .getOrDefault("LOCAL_PROCESSOR_PORT", "9001"));
        FileProcessingLambda processor = new FileProcessingLambda();
        Thread worker = new Thread(
                () -> processEvents(processor),
                "local-s3-event-worker");
        worker.start();

        HttpServer server = HttpServer.create(
                new InetSocketAddress("0.0.0.0", port),
                0);
        server.createContext("/events", exchange ->
                handleEvent(exchange, processor));
        server.start();

        LOGGER.info("Local S3-event handler listening on port {}", port);
    }

    private static void handleEvent(
            HttpExchange exchange,
            FileProcessingLambda processor) throws IOException {

        try (exchange) {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }

            try {
                S3Event event = parseEvent(
                        readRequestBody(exchange.getRequestBody()));
                if (event.getRecords() == null ||
                        event.getRecords().isEmpty()) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                if (!EVENT_QUEUE.offer(event)) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
            } catch (RequestTooLargeException exception) {
                exchange.sendResponseHeaders(413, -1);
                return;
            } catch (Exception exception) {
                LOGGER.error("Unable to accept local S3 event", exception);
                exchange.sendResponseHeaders(400, -1);
                return;
            }

            exchange.sendResponseHeaders(202, -1);
        }
    }

    static S3Event parseEvent(String json) throws IOException {
        JsonNode event = OBJECT_MAPPER.readTree(json);
        JsonNode recordsNode = event.path("Records");
        if (recordsNode.isMissingNode()) {
            recordsNode = event.path("records");
        }
        if (!recordsNode.isArray()) {
            throw new IOException("S3 event must contain a Records array");
        }
        if (recordsNode.size() > MAXIMUM_EVENT_RECORDS) {
            throw new RequestTooLargeException(
                    "S3 event contains too many records");
        }

        List<S3EventNotification.S3EventNotificationRecord> records =
                new ArrayList<>();
        for (JsonNode record : recordsNode) {
            JsonNode s3 = record.path("s3");
            JsonNode bucket = s3.path("bucket");
            JsonNode object = s3.path("object");
            String key = requiredText(object, "key");

            var bucketEntity =
                    new S3EventNotification.S3BucketEntity(
                            requiredText(bucket, "name"),
                            null,
                            textOrNull(bucket, "arn"));
            var objectEntity =
                    new S3EventNotification.S3ObjectEntity(
                            key,
                            optionalLong(object, "size"),
                            textOrNull(object, "eTag"),
                            textOrNull(object, "versionId"),
                            textOrNull(object, "sequencer"));
            var s3Entity =
                    new S3EventNotification.S3Entity(
                            textOrNull(s3, "configurationId"),
                            bucketEntity,
                            objectEntity,
                            textOrNull(s3, "s3SchemaVersion"));

            records.add(
                    new S3EventNotification.S3EventNotificationRecord(
                            textOrNull(record, "awsRegion"),
                            textOrNull(record, "eventName"),
                            textOrNull(record, "eventSource"),
                            textOrNull(record, "eventTime"),
                            textOrNull(record, "eventVersion"),
                            null,
                            null,
                            s3Entity,
                            null));
        }
        return new S3Event(records);
    }

    static String readRequestBody(InputStream requestBody)
            throws IOException {
        byte[] body = requestBody.readNBytes(
                MAXIMUM_REQUEST_BODY_BYTES + 1);
        if (body.length > MAXIMUM_REQUEST_BODY_BYTES) {
            throw new RequestTooLargeException(
                    "S3 event request body exceeds the size limit");
        }
        return new String(body, StandardCharsets.UTF_8);
    }

    private static String requiredText(JsonNode node, String field)
            throws IOException {
        String value = textOrNull(node, field);
        if (value == null || value.isBlank()) {
            throw new IOException("S3 event is missing required field: " + field);
        }
        return value;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static Long optionalLong(JsonNode node, String field)
            throws IOException {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new IOException("S3 event field must be an integer: " + field);
        }
        return value.longValue();
    }

    static final class RequestTooLargeException extends IOException {

        private RequestTooLargeException(String message) {
            super(message);
        }
    }

    private static void processEvents(FileProcessingLambda processor) {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                S3Event event = EVENT_QUEUE.take();
                for (int attempt = 1; attempt <= MAXIMUM_ATTEMPTS; attempt++) {
                    try {
                        processor.handleRequest(event, null);
                        break;
                    } catch (Exception exception) {
                        LOGGER.error(
                                "Local S3 event attempt failed. attempt={}/{}",
                                attempt,
                                MAXIMUM_ATTEMPTS,
                                exception);
                        if (attempt < MAXIMUM_ATTEMPTS) {
                            TimeUnit.SECONDS.sleep(1);
                        }
                    }
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
