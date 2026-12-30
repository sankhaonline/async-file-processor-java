package com.aig.fileprocessor.service;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.repository.JobRepository;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

final class UploadReservation {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();
    private final JobRepository repository;
    private final S3Client s3;
    private final String bucket;
    private final String localEndpoint;

    UploadReservation(JobRepository repository, S3Client s3, String bucket, String localEndpoint) {
        this.repository = repository;
        this.s3 = s3;
        this.bucket = bucket;
        this.localEndpoint = localEndpoint;
    }

    Job reconcile(Job job) {
        Long deadline = job.getUploadReservationUntilEpochSeconds();
        if (job.getStatus() != JobStatus.PENDING || deadline == null ||
                deadline > Instant.now().getEpochSecond()) {
            return job;
        }

        boolean missing = false;
        try {
            s3.headObject(HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(job.getJobId() + "/" + job.getFileName())
                    .build());
        } catch (S3Exception exception) {
            if (exception.statusCode() != 404) {
                throw exception;
            }
            missing = true;
        }
        if (!missing) {
            try {
                publishLocalProcessingEvent(job.getJobId() + "/" + job.getFileName());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Local processing event publication interrupted", exception);
            } catch (IOException exception) {
                throw new IllegalStateException("Unable to publish local processing event", exception);
            }
        }
        if (job.getRetryCount() == null) {
            throw new IllegalStateException("Reserved upload has no retry count: " + job.getJobId());
        }
        repository.resolveExpiredUpload(job.getJobId(), deadline, missing, job.getRetryCount());
        return repository.findById(job.getJobId())
                .orElseThrow(() -> new IllegalStateException("Job not found: " + job.getJobId()));
    }

    void publishLocalProcessingEvent(String objectKey) throws IOException, InterruptedException {
        if (localEndpoint == null || localEndpoint.isBlank()) return;
        String encodedKey = URLEncoder.encode(objectKey, StandardCharsets.UTF_8);
        Map<String, Object> event = Map.of(
                "Records", List.of(Map.of(
                        "eventVersion", "2.1",
                        "eventSource", "aws:s3",
                        "awsRegion", "eu-central-1",
                        "eventTime", Instant.now().toString(),
                        "eventName", "ObjectCreated:Put",
                        "s3", Map.of(
                                "s3SchemaVersion", "1.0",
                                "bucket", Map.of("name", bucket, "arn", "arn:aws:s3:::" + bucket),
                                "object", Map.of("key", encodedKey)))));
        String requestBody;
        try {
            requestBody = OBJECT_MAPPER.writeValueAsString(event);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to serialize local S3 processing event", exception);
        }
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(localEndpoint))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build();
        HttpResponse<Void> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.discarding());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException(
                    "Local processor event endpoint returned HTTP " + response.statusCode());
        }
    }
}
