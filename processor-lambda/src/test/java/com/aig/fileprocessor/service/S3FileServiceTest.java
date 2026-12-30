package com.aig.fileprocessor.service;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class S3FileServiceTest {

    @Test
    void readsObjectContentsAndReportsObjectSize() {
        S3Client client = mock(S3Client.class);
        S3ClientBuilder builder = mock(S3ClientBuilder.class);
        when(builder.region(any(Region.class))).thenReturn(builder);
        when(builder.credentialsProvider(any(AwsCredentialsProvider.class)))
                .thenReturn(builder);
        when(builder.build()).thenReturn(client);

        try (var s3ClientClass = mockStatic(S3Client.class)) {
            s3ClientClass.when(S3Client::builder).thenReturn(builder);
            S3FileService service = new S3FileService();
            when(client.getObjectAsBytes(any(GetObjectRequest.class)))
                    .thenReturn(ResponseBytes.fromByteArray(
                            GetObjectResponse.builder().build(),
                            "file contents".getBytes(StandardCharsets.UTF_8)));
            when(client.headObject(any(HeadObjectRequest.class)))
                    .thenReturn(HeadObjectResponse.builder()
                            .contentLength(14L)
                            .build());

            assertEquals(
                    "file contents",
                    service.readObject("uploads", "job-1/input.txt"));
            assertEquals(
                    14L,
                    service.getObjectSize("uploads", "job-1/input.txt"));
        }
    }

}
