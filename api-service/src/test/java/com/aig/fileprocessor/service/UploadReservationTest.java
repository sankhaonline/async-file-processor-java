package com.aig.fileprocessor.service;

import com.aig.fileprocessor.model.Job;
import com.aig.fileprocessor.model.JobStatus;
import com.aig.fileprocessor.repository.JobRepository;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UploadReservationTest {
    @Test
    void replaysLocalEventForRecoveredObject() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> body = new AtomicReference<>();
        server.createContext("/events", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        server.start();
        try {
            JobRepository repository = mock(JobRepository.class);
            S3Client s3 = mock(S3Client.class);
            when(repository.findById("job")).thenReturn(Optional.of(new Job()));
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/events";
            new UploadReservation(repository, s3, "bucket", endpoint).reconcile(pending());
            org.junit.jupiter.api.Assertions.assertTrue(body.get().contains("job%2Finput.txt"));
            verify(repository).resolveExpiredUpload("job", 1, false, 0);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void reconcilesExistingAndMissingObjects() {
        for (boolean missing : new boolean[] {false, true}) {
            JobRepository repository = mock(JobRepository.class);
            S3Client s3 = mock(S3Client.class);
            Job job = pending();
            Job current = new Job();
            when(repository.findById("job")).thenReturn(Optional.of(current));
            if (missing) {
                when(s3.headObject(any(HeadObjectRequest.class)))
                        .thenThrow(S3Exception.builder().statusCode(404).build());
            }
            assertSame(current, new UploadReservation(repository, s3, "bucket", "").reconcile(job));
            verify(repository).resolveExpiredUpload("job", 1, missing, 0);
        }
    }

    @Test
    void propagatesAccessErrorsWithoutFailingJob() {
        JobRepository repository = mock(JobRepository.class);
        S3Client s3 = mock(S3Client.class);
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(403).build());
        assertThrows(S3Exception.class, () -> new UploadReservation(repository, s3, "bucket", "").reconcile(pending()));
        verify(repository, never()).resolveExpiredUpload(any(), anyLong(), anyBoolean(), anyInt());
    }

    @Test
    void returnsCurrentJobIfProcessingWinsRace() {
        JobRepository repository = mock(JobRepository.class);
        S3Client s3 = mock(S3Client.class);
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(404).build());
        Job processing = new Job();
        processing.setStatus(JobStatus.PROCESSING);
        when(repository.findById("job")).thenReturn(Optional.of(processing));
        assertSame(processing, new UploadReservation(repository, s3, "bucket", "").reconcile(pending()));
    }

    private Job pending() {
        Job job = Job.create("job", "input.txt", "corr", "key", 1);
        job.setUploadReservationUntilEpochSeconds(1L);
        return job;
    }
}
