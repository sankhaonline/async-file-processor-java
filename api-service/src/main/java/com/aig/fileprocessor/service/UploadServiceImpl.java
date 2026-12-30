package com.aig.fileprocessor.service;

import com.aig.fileprocessor.dto.CompleteMultipartUploadRequest;
import com.aig.fileprocessor.dto.MultipartUploadPartResponse;
import com.aig.fileprocessor.dto.MultipartUploadRequest;
import com.aig.fileprocessor.dto.MultipartUploadResponse;
import com.aig.fileprocessor.dto.UploadResponse;
import com.aig.fileprocessor.exception.JobNotFoundException;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.repository.JobRepository;
import com.aig.fileprocessor.validation.FileValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.UploadPartPresignRequest;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

@Service
public class UploadServiceImpl implements UploadService {
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 200;
    private static final int MAX_MULTIPART_PARTS = 10_000;
    private static final Logger LOGGER = LoggerFactory.getLogger(UploadServiceImpl.class);

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;
    private final JobRepository repository;
    private final FileValidator fileValidator;

    @Value("${app.s3.bucket}")
    private String bucketName;
    @Value("${app.local-processing.event-endpoint:}")
    private String localProcessingEndpoint;
    @Value("${app.retention-days:30}")
    private long retentionDays;
    @Value("${app.upload.multipart-reservation-seconds:86400}")
    private long multipartReservationSeconds;
    @Value("${app.upload.multipart-part-size-bytes:10485760}")
    private long multipartPartSizeBytes;
    @Value("${app.upload.presign-duration-seconds:900}")
    private long presignDurationSeconds;

    @Autowired
    public UploadServiceImpl(
            S3Client s3Client,
            S3Presigner s3Presigner,
            JobRepository repository,
            FileValidator fileValidator) {
        this.s3Client = s3Client;
        this.s3Presigner = s3Presigner;
        this.repository = repository;
        this.fileValidator = fileValidator;
    }

    UploadServiceImpl(
            S3Client s3Client,
            JobRepository repository,
            FileValidator fileValidator) {
        this(s3Client, null, repository, fileValidator);
    }

    @Override
    public UploadResponse upload(MultipartFile file, String idempotencyKey, String ownerId) {
        fileValidator.validate(file);
        validateIdempotencyKey(idempotencyKey);
        Job job = createJob(file.getOriginalFilename(), file.getSize(), idempotencyKey,
                ownerId, 300);
        String objectKey = objectKey(job);
        boolean fileUploaded = false;
        String uploadedVersionId = null;
        boolean jobPersisted = false;
        UploadReservation reservation = reservation();
        String previousCorrelationId = MDC.get("correlationId");
        MDC.put("correlationId", job.getCorrelationId());
        try {
            var existing = persistJob(job, idempotencyKey);
            if (existing.isPresent()) {
                return duplicateResponse(existing.get());
            }
            jobPersisted = true;
            var uploadResult = s3Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(bucketName)
                            .key(objectKey)
                            .contentType(file.getContentType())
                            .build(),
                    RequestBody.fromBytes(file.getBytes()));
            uploadedVersionId = uploadResult.versionId();
            fileUploaded = true;
            reservation.publishLocalProcessingEvent(objectKey);
            finishReservation(job);
            return new UploadResponse(job.getJobId(), JobStatus.PENDING, job.getCorrelationId());
        } catch (Exception exception) {
            if (exception instanceof ResponseStatusException responseStatusException) {
                throw responseStatusException;
            }
            LOGGER.error("Upload failed. jobId={}", job.getJobId(), exception);
            if (jobPersisted) {
                handleRollback(job, objectKey, fileUploaded, uploadedVersionId, exception);
            }
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new RuntimeException("File upload failed", exception);
        } finally {
            restoreCorrelation(previousCorrelationId);
        }
    }

    @Override
    public MultipartUploadResponse createMultipartUpload(
            MultipartUploadRequest request, String idempotencyKey, String ownerId) {
        validateIdempotencyKey(idempotencyKey);
        fileValidator.validateMetadata(request.fileName(), request.contentType(), request.fileSizeBytes());
        Job job = createJob(request.fileName(), request.fileSizeBytes(), idempotencyKey,
                ownerId, multipartReservationSeconds);
        var existing = persistJob(job, idempotencyKey);
        if (existing.isPresent()) {
            return multipartResponse(existing.get());
        }
        try {
            var created = s3Client.createMultipartUpload(CreateMultipartUploadRequest.builder()
                    .bucket(bucketName)
                    .key(objectKey(job))
                    .contentType(request.contentType())
                    .build());
            job.setMultipartUploadId(created.uploadId());
            repository.update(job);
            return multipartResponse(job);
        } catch (RuntimeException exception) {
            repository.failUnprocessedUpload(job.getJobId(), message(exception));
            throw exception;
        }
    }

    @Override
    public MultipartUploadPartResponse presignMultipartPart(
            String jobId, int partNumber, String ownerId) {
        if (partNumber < 1 || partNumber > MAX_MULTIPART_PARTS) {
            throw new IllegalArgumentException("S3 part number must be between 1 and 10000");
        }
        Job job = ownedJob(jobId, ownerId);
        requireActiveMultipart(job);
        if (s3Presigner == null) {
            throw new IllegalStateException("S3 presigner is not configured");
        }
        Instant now = Instant.now();
        Duration duration = Duration.ofSeconds(presignDurationSeconds);
        var uploadPart = UploadPartRequest.builder()
                .bucket(bucketName)
                .key(objectKey(job))
                .uploadId(job.getMultipartUploadId())
                .partNumber(partNumber)
                .build();
        var url = s3Presigner.presignUploadPart(UploadPartPresignRequest.builder()
                        .signatureDuration(duration)
                        .uploadPartRequest(uploadPart)
                        .build())
                .url();
        return new MultipartUploadPartResponse(partNumber, url, now.plus(duration));
    }

    @Override
    public UploadResponse completeMultipartUpload(
            String jobId, CompleteMultipartUploadRequest request, String ownerId) {
        Job job = ownedJob(jobId, ownerId);
        requireActiveMultipart(job);
        List<CompletedPart> parts = validateCompletedParts(request);
        var builder = software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest.builder()
                .bucket(bucketName)
                .key(objectKey(job))
                .uploadId(job.getMultipartUploadId())
                .multipartUpload(CompletedMultipartUpload.builder().parts(parts).build());
        try {
            s3Client.completeMultipartUpload(builder.build());
            reservation().publishLocalProcessingEvent(objectKey(job));
            finishReservation(job);
            return new UploadResponse(jobId, JobStatus.PENDING, job.getCorrelationId());
        } catch (Exception exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new RuntimeException("Multipart upload completion failed", exception);
        }
    }

    @Override
    public void abortMultipartUpload(String jobId, String ownerId) {
        Job job = ownedJob(jobId, ownerId);
        requireActiveMultipart(job);
        try {
            s3Client.abortMultipartUpload(AbortMultipartUploadRequest.builder()
                    .bucket(bucketName)
                    .key(objectKey(job))
                    .uploadId(job.getMultipartUploadId())
                    .build());
        } finally {
            repository.failUnprocessedUpload(jobId, "Multipart upload was aborted");
        }
    }

    private Job createJob(
            String fileName, long fileSize, String idempotencyKey,
            String ownerId, long reservationSeconds) {
        Job job = Job.create(
                UUID.randomUUID().toString(),
                fileName,
                correlationId(),
                idempotencyKey,
                ownerId,
                fileSize);
        Instant now = Instant.now();
        job.setExpiresAtEpochSeconds(now.plusSeconds(retentionDays * 24 * 60 * 60).getEpochSecond());
        job.setUploadReservationUntilEpochSeconds(now.plusSeconds(reservationSeconds).getEpochSecond());
        return job;
    }

    private String correlationId() {
        String current = MDC.get("correlationId");
        return current == null || current.isBlank() ? UUID.randomUUID().toString() : current;
    }

    private java.util.Optional<Job> persistJob(Job job, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            repository.save(job);
            return java.util.Optional.empty();
        }
        return repository.saveIfIdempotencyKeyAvailable(job);
    }

    private UploadResponse duplicateResponse(Job job) {
        Job reconciled = reservation().reconcile(job);
        if (reconciled.getStatus() == JobStatus.FAILED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This idempotency key belongs to a failed upload. Retry to start a new upload attempt.");
        }
        if (reconciled.getStatus() == JobStatus.PENDING
                && reconciled.getUploadReservationUntilEpochSeconds() != null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Upload is still being prepared. Retry with the same idempotency key.");
        }
        return new UploadResponse(
                reconciled.getJobId(), reconciled.getStatus(), reconciled.getCorrelationId());
    }

    private MultipartUploadResponse multipartResponse(Job job) {
        int partCount = (int) ((job.getFileSizeBytes() + multipartPartSizeBytes - 1) / multipartPartSizeBytes);
        if (partCount < 1 || partCount > MAX_MULTIPART_PARTS) {
            throw new IllegalArgumentException("File requires too many multipart parts");
        }
        return new MultipartUploadResponse(
                job.getJobId(), job.getStatus(), job.getCorrelationId(),
                multipartPartSizeBytes, partCount);
    }

    private Job ownedJob(String jobId, String ownerId) {
        return repository.findByIdAndOwner(jobId, ownerId)
                .orElseThrow(() -> new JobNotFoundException(jobId));
    }

    private static void requireActiveMultipart(Job job) {
        if (job.getStatus() != JobStatus.PENDING
                || job.getMultipartUploadId() == null
                || job.getMultipartUploadId().isBlank()
                || job.getUploadReservationUntilEpochSeconds() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Multipart upload is not active");
        }
    }

    private static List<CompletedPart> validateCompletedParts(
            CompleteMultipartUploadRequest request) {
        if (request == null || request.parts() == null || request.parts().isEmpty()) {
            throw new IllegalArgumentException("At least one completed multipart part is required");
        }
        var numbers = new HashSet<Integer>();
        var parts = request.parts().stream()
                .sorted(java.util.Comparator.comparingInt(
                        CompleteMultipartUploadRequest.CompletedPart::partNumber))
                .map(part -> {
                    if (part.partNumber() < 1 || part.partNumber() > MAX_MULTIPART_PARTS
                            || part.eTag() == null || part.eTag().isBlank()
                            || !numbers.add(part.partNumber())) {
                        throw new IllegalArgumentException("Completed parts must have unique valid numbers and ETags");
                    }
                    return CompletedPart.builder()
                            .partNumber(part.partNumber())
                            .eTag(part.eTag())
                            .build();
                })
                .toList();
        return List.copyOf(parts);
    }

    private void finishReservation(Job job) {
        if (!repository.finishUploadReservation(
                job.getJobId(), job.getUploadReservationUntilEpochSeconds())) {
            throw new IllegalStateException("Upload reservation expired before upload completed");
        }
    }

    private UploadReservation reservation() {
        return new UploadReservation(
                repository, s3Client, bucketName, localProcessingEndpoint);
    }

    private static String objectKey(Job job) {
        return job.getJobId() + "/" + job.getFileName();
    }

    private void handleRollback(
            Job job, String objectKey, boolean fileUploaded,
            String uploadedVersionId, Exception originalException) {
        boolean failed = false;
        try {
            failed = repository.failUnprocessedUpload(job.getJobId(), message(originalException));
        } catch (Exception updateException) {
            LOGGER.error("Failed updating FAILED status. jobId={}", job.getJobId(), updateException);
        }
        if (fileUploaded && failed) {
            try {
                var delete = DeleteObjectRequest.builder().bucket(bucketName).key(objectKey);
                if (uploadedVersionId != null && !uploadedVersionId.isBlank()) {
                    delete.versionId(uploadedVersionId);
                }
                s3Client.deleteObject(delete.build());
            } catch (Exception rollbackException) {
                LOGGER.error("S3 rollback failed. jobId={}", job.getJobId(), rollbackException);
            }
        }
    }

    private static String message(Exception exception) {
        return exception.getMessage() == null
                ? exception.getClass().getSimpleName()
                : exception.getMessage();
    }

    private static void restoreCorrelation(String previousCorrelationId) {
        if (previousCorrelationId == null) {
            MDC.remove("correlationId");
        } else {
            MDC.put("correlationId", previousCorrelationId);
        }
    }

    private static void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey != null && idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "X-Idempotency-Key must not exceed " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters");
        }
    }
}
