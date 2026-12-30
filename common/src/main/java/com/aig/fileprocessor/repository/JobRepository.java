package com.aig.fileprocessor.repository;

import com.aig.fileprocessor.model.Job;

import java.util.Optional;

public interface JobRepository {

    Job save(Job job);

    Optional<Job> findById(String jobId);

    default Optional<Job> findByIdAndOwner(String jobId, String ownerId) {
        return findById(jobId)
                .filter(job -> ownerId != null && ownerId.equals(job.getOwnerId()));
    }

    Job update(Job job);

    default boolean failUnprocessedUpload(String jobId, String message) {
        throw new UnsupportedOperationException(
                "Atomic upload rollback is not supported");
    }

    default boolean finishUploadReservation(String jobId, long deadline) {
        throw new UnsupportedOperationException("Upload reservation finalization is not supported");
    }

    default boolean resolveExpiredUpload(String jobId, long deadline, boolean missing, int retryCount) {
        throw new UnsupportedOperationException("Upload reservation recovery is not supported");
    }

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