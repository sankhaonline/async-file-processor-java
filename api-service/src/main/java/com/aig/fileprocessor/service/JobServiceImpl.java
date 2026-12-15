package com.aig.fileprocessor.service;

import com.aig.fileprocessor.dto.JobResponse;
import com.aig.fileprocessor.exception.JobNotFoundException;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.repository.JobRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.time.Instant;

@Service
public class JobServiceImpl implements JobService {

    private final JobRepository jobRepository;
    private final int maximumAttempts;

    private final ObjectMapper objectMapper =
            new ObjectMapper();

    public JobServiceImpl(
            JobRepository jobRepository,
            @org.springframework.beans.factory.annotation.Value("${app.processing.max-retries:2}") int maximumRetries) {

        this.jobRepository = jobRepository;
        this.maximumAttempts = maximumRetries + 1;
    }

    @Override
    public JobResponse getJob(String jobId) {

        Job job = jobRepository.findById(jobId)
                .orElseThrow(() ->
                        new JobNotFoundException(jobId));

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
            job = jobRepository.findById(jobId)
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