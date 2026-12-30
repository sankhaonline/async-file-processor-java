package com.aig.fileprocessor.service;

import com.aig.fileprocessor.model.FileProcessingResult;
import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.model.ProcessingClaimResult;
import com.aig.fileprocessor.repository.DynamoJobRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class JobStatusService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(JobStatusService.class);

    private final DynamoJobRepository jobRepository;

    private final ObjectMapper objectMapper =
            new ObjectMapper();

    public JobStatusService(
            DynamoJobRepository jobRepository) {

        this.jobRepository = jobRepository;
    }

    /**
     * Atomically transition:
     * PENDING -> PROCESSING
     *
     * The lease allows another invocation to recover a timed-out execution.
     */
    public ProcessingClaimResult claimForProcessing(
            String jobId,
            int maximumAttempts,
            long leaseSeconds,
            String claimToken) {

        ProcessingClaimResult result =
                jobRepository.claimForProcessing(
                        jobId,
                        maximumAttempts,
                        leaseSeconds,
                        claimToken);

        if (result == ProcessingClaimResult.CLAIMED) {

            LOGGER.info(
                    "Job claimed for processing. jobId={}",
                    jobId);
        } else if (result == ProcessingClaimResult.IN_PROGRESS) {

            LOGGER.info(
                    "Job has an active processing lease. jobId={}",
                    jobId);
        }

        return result;
    }

    public void markDone(
            String jobId,
            FileProcessingResult result,
            String claimToken) {

        try {

            String resultJson =
                    objectMapper.writeValueAsString(
                            result);

            jobRepository.completeProcessing(jobId, claimToken, resultJson);

        } catch (JsonProcessingException ex) {

            throw new RuntimeException(
                    "Failed to serialize processing result",
                    ex);
        }

        LOGGER.info(
                "Job moved to DONE. jobId={}",
                jobId);
    }

    public void recordProcessingFailure(
            String jobId,
            String errorMessage,
            int maximumAttempts,
            String claimToken) {

        Job job = getJob(jobId);

        int attemptCount = job.getRetryCount() == null
                ? 0
                : job.getRetryCount();
        JobStatus status = attemptCount >= maximumAttempts
                ? JobStatus.FAILED
                : JobStatus.PENDING;
        jobRepository.failProcessing(jobId, claimToken, status, errorMessage);

        LOGGER.warn(
                "Processing attempt failed. jobId={}, attemptCount={}, status={}, error={}",
                jobId,
                attemptCount,
                status,
                errorMessage);
    }

    public Job getJob(
            String jobId) {

        return jobRepository.findById(jobId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Job not found: " + jobId));
    }

}