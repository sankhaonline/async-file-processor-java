package com.aig.fileprocessor.service;

import com.aig.fileprocessor.dto.UploadResponse;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.repository.JobRepository;
import com.aig.fileprocessor.validation.FileValidator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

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
import java.util.UUID;

@Service
public class UploadServiceImpl implements UploadService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 200;

    private static final Logger LOGGER =
            LoggerFactory.getLogger(
                    UploadServiceImpl.class);

    private static final ObjectMapper OBJECT_MAPPER =
            new ObjectMapper();
    private static final HttpClient HTTP_CLIENT =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(3))
                    .build();

    private final S3Client s3Client;
    private final JobRepository repository;
    private final FileValidator fileValidator;

    @Value("${app.s3.bucket}")
    private String bucketName;

    @Value("${app.local-processing.event-endpoint:}")
    private String localProcessingEndpoint;

    @Value("${app.retention-days:30}")
    private long retentionDays;

    public UploadServiceImpl(
            S3Client s3Client,
            JobRepository repository,
            FileValidator fileValidator) {

        this.s3Client = s3Client;
        this.repository = repository;
        this.fileValidator = fileValidator;
    }

    @Override
    public UploadResponse upload(
            MultipartFile file,
            String idempotencyKey) {

        fileValidator.validate(file);
        validateIdempotencyKey(idempotencyKey);

        String jobId =
                UUID.randomUUID()
                        .toString();

        String previousCorrelationId = MDC.get("correlationId");
        String correlationId = previousCorrelationId;
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
            MDC.put("correlationId", correlationId);
        }

        String objectKey =
                "%s/%s".formatted(
                        jobId,
                        file.getOriginalFilename());

        Job job =
                Job.create(
                        jobId,
                        file.getOriginalFilename(),
                        correlationId,
                        idempotencyKey,
                        file.getSize());
        job.setExpiresAtEpochSeconds(
                Instant.now().plusSeconds(
                                retentionDays * 24 * 60 * 60)
                        .getEpochSecond());

        boolean fileUploaded = false;
        String uploadedVersionId = null;
        boolean jobPersisted = false;

        try {

            LOGGER.info(
                    "Creating new job. jobId={}, correlationId={}, hasIdempotencyKey={}",
                    jobId,
                    correlationId,
                    idempotencyKey != null && !idempotencyKey.isBlank());

            if (idempotencyKey == null ||
                    idempotencyKey.isBlank()) {
                repository.save(job);
                jobPersisted = true;
            } else {
                var existingJob =
                        repository.saveIfIdempotencyKeyAvailable(job);
                if (existingJob.isPresent()) {
                    Job existing = existingJob.get();
                    if (existing.getStatus() == JobStatus.FAILED) {
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "This idempotency key belongs to a failed upload. Retry to start a new upload attempt.");
                    }
                    LOGGER.info(
                            "Duplicate upload prevented. Returning existing job. jobId={}, hasIdempotencyKey=true",
                            existing.getJobId());
                    return new UploadResponse(
                            existing.getJobId(),
                            existing.getStatus(),
                            existing.getCorrelationId());
                }
                jobPersisted = true;
            }

            LOGGER.info(
                    "Uploading file to S3. jobId={}, bucket={}",
                    jobId,
                    bucketName);

            var uploadResult = s3Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(bucketName)
                            .key(objectKey)
                            .contentType(
                                    file.getContentType())
                            .build(),
                    RequestBody.fromBytes(
                            file.getBytes())
            );

            uploadedVersionId = uploadResult.versionId();
            fileUploaded = true;

            publishLocalProcessingEvent(objectKey);

            LOGGER.info(
                    "Upload completed successfully. jobId={}",
                    jobId);

            return new UploadResponse(
                    jobId,
                    JobStatus.PENDING,
                    correlationId);

        } catch (Exception exception) {

            if (exception instanceof ResponseStatusException responseStatusException) {
                throw responseStatusException;
            }

            LOGGER.error(
                    "Upload failed. jobId={}",
                    jobId,
                    exception);

            if (jobPersisted) {
                handleRollback(
                        job,
                        objectKey,
                        fileUploaded,
                        uploadedVersionId,
                        exception);
            }

            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }

            throw new RuntimeException(
                    "File upload failed",
                    exception);

        } finally {

            if (previousCorrelationId == null) {
                MDC.remove("correlationId");
            } else {
                MDC.put("correlationId", previousCorrelationId);
            }
        }
    }

    private void publishLocalProcessingEvent(
            String objectKey) throws IOException, InterruptedException {

        if (localProcessingEndpoint == null ||
                localProcessingEndpoint.isBlank()) {
            return;
        }

        String encodedKey = URLEncoder.encode(
                objectKey,
                StandardCharsets.UTF_8);
        Map<String, Object> event = Map.of(
                "Records",
                List.of(Map.of(
                        "eventVersion", "2.1",
                        "eventSource", "aws:s3",
                        "awsRegion", "eu-central-1",
                        "eventTime", Instant.now().toString(),
                        "eventName", "ObjectCreated:Put",
                        "s3", Map.of(
                                "s3SchemaVersion", "1.0",
                                "bucket", Map.of(
                                        "name", bucketName,
                                        "arn", "arn:aws:s3:::" + bucketName),
                                "object", Map.of("key", encodedKey)))));

        String requestBody;
        try {
            requestBody = OBJECT_MAPPER.writeValueAsString(event);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Unable to serialize local S3 processing event",
                    exception);
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(localProcessingEndpoint))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build();
        HttpResponse<Void> response = HTTP_CLIENT.send(
                request,
                HttpResponse.BodyHandlers.discarding());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException(
                    "Local processor event endpoint returned HTTP "
                            + response.statusCode());
        }
    }

    private void handleRollback(
            Job job,
            String objectKey,
            boolean fileUploaded,
            String uploadedVersionId,
            Exception originalException) {

        if (fileUploaded) {

            try {

                var deleteRequest = DeleteObjectRequest.builder()
                        .bucket(bucketName)
                        .key(objectKey);
                if (uploadedVersionId != null && !uploadedVersionId.isBlank()) {
                    deleteRequest.versionId(uploadedVersionId);
                }
                s3Client.deleteObject(deleteRequest.build());

                LOGGER.info(
                        "Rollback successful. S3 object removed. jobId={}",
                        job.getJobId());

            } catch (Exception rollbackException) {

                LOGGER.error(
                        "S3 rollback failed. jobId={}",
                        job.getJobId(),
                        rollbackException);
            }

        }

        try {

            job.setStatus(
                    JobStatus.FAILED);

            job.setErrorMessage(
                    originalException.getMessage());

            repository.update(job);

        } catch (Exception updateException) {

            LOGGER.error(
                    "Failed updating FAILED status. jobId={}",
                    job.getJobId(),
                    updateException);
        }
    }

    private static void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey != null &&
                idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "X-Idempotency-Key must not exceed "
                            + MAX_IDEMPOTENCY_KEY_LENGTH
                            + " characters");
        }
    }
}