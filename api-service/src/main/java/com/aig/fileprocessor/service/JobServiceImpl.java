package com.aig.fileprocessor.service;

import com.aig.fileprocessor.dto.JobResponse;
import com.aig.fileprocessor.exception.JobNotFoundException;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.repository.JobRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.S3Client;

import java.time.Instant;
import java.util.function.Supplier;

@Service
public class JobServiceImpl implements JobService {

    private final JobRepository jobRepository;
    private final int maximumAttempts;
    private final UploadReservation reservation;

    private final ObjectMapper objectMapper =
            new ObjectMapper();

    public JobServiceImpl(
            JobRepository jobRepository,
            @org.springframework.beans.factory.annotation.Value("${app.processing.max-retries:2}") int maximumRetries,
            S3Client s3Client,
            @org.springframework.beans.factory.annotation.Value("${app.s3.bucket}") String bucketName,
            @org.springframework.beans.factory.annotation.Value("${app.local-processing.event-endpoint:}") String localEndpoint) {

        this.jobRepository = jobRepository;
        this.maximumAttempts = maximumRetries + 1;
        this.reservation = new UploadReservation(jobRepository, s3Client, bucketName, localEndpoint);
    }

    @Override
    public JobResponse getJob(String jobId, String ownerId) {
        return getJob(jobId, () -> jobRepository.findByIdAndOwner(jobId, ownerId));
    }

    @Override
    public JobResponse getJob(String jobId) {
        return getJob(jobId, () -> jobRepository.findById(jobId));
    }

    private JobResponse getJob(String jobId, Supplier<java.util.Optional<Job>> lookup) {
        Job job = lookup.get()
                .orElseThrow(() ->
                        new JobNotFoundException(jobId));

        job = reservation.reconcile(job);
        long now = Instant.now().getEpochSecond();
        if (job.getStatus() == JobStatus.PROCESSING &&
                job.getRetryCount() != null &&
                job.getRetryCount() >= maximumAttempts &&
                (job.getProcessingLeaseUntilEpochSeconds() == null ||
                        job.getProcessingLeaseUntilEpochSeconds() <= now)) {
            jobRepository.failExpiredProcessing(
                    jobId,
                    now,
                    maximumAttempts);
            job = lookup.get()
                    .orElseThrow(() ->
                            new JobNotFoundException(jobId));
        }

        JsonNode result = null;

        try {

            if (job.getResultJson() != null &&
                    !job.getResultJson().isBlank()) {

                result =
                        objectMapper.readTree(
                                job.getResultJson());
            }

        } catch (Exception e) {

            throw new RuntimeException(
                    "Unable to deserialize processing result",
                    e);
        }

        return new JobResponse(
                job.getJobId(),
                job.getStatus(),
                result,
                job.getErrorMessage()
        );
    }
}