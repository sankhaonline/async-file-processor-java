package com.aig.fileprocessor.repository;

import com.aig.fileprocessor.model.Job;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;

class JobRepositoryDefaultMethodsTest {

    @Test
    void unsupportedOptionalRepositoryOperationsFailExplicitly() {
        JobRepository repository = new JobRepository() {
            @Override
            public Job save(Job job) {
                return job;
            }

            @Override
            public Optional<Job> findById(String jobId) {
                return Optional.empty();
            }

            @Override
            public Job update(Job job) {
                return job;
            }

            @Override
            public Optional<Job> findByIdempotencyKey(String idempotencyKey) {
                return Optional.empty();
            }
        };

        assertThrows(
                UnsupportedOperationException.class,
                () -> repository.saveIfIdempotencyKeyAvailable(new Job()));
        assertThrows(
                UnsupportedOperationException.class,
                () -> repository.failExpiredProcessing("job-1", 10L, 3));
    }
}
