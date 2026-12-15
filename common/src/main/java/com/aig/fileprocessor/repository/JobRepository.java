package com.aig.fileprocessor.repository;

import com.aig.fileprocessor.model.Job;

import java.util.Optional;

public interface JobRepository {

    Job save(Job job);

    Optional<Job> findById(String jobId);

    Job update(Job job);

    Optional<Job> findByIdempotencyKey(
            String idempotencyKey);

    default Optional<Job> saveIfIdempotencyKeyAvailable(Job job) {
        throw new UnsupportedOperationException(
                "Atomic idempotent job creation is not supported");
    }

    default boolean failExpiredProcessing(
            String jobId,
            long nowEpochSeconds,
            int maximumAttempts) {
        throw new UnsupportedOperationException(
                "Expired processing recovery is not supported");
    }
}