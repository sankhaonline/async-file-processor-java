package com.aig.fileprocessor.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.S3Configuration;

import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;

public class S3FileService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(S3FileService.class);

    private final S3Client s3Client;

    public S3FileService() {

        String region =
                System.getenv()
                        .getOrDefault(
                                "AWS_REGION",
                                "eu-central-1");

        var builder = S3Client.builder()
                .region(Region.of(region))
                .credentialsProvider(
                        DefaultCredentialsProvider.builder().build());
        String endpoint = System.getenv("S3_ENDPOINT");
        if (endpoint != null && !endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint))
                    .serviceConfiguration(S3Configuration.builder()
                            .pathStyleAccessEnabled(true)
                            .build());
        }
        this.s3Client = builder.build();
    }

    public String readObject(
            String bucketName,
            String objectKey) {

        LOGGER.info(
                "Reading file from S3. bucket={}",
                bucketName);

        GetObjectRequest request =
                GetObjectRequest.builder()
                        .bucket(bucketName)
                        .key(objectKey)
                        .build();

        ResponseBytes<GetObjectResponse> response =
                s3Client.getObjectAsBytes(request);

        String content =
                response.asString(StandardCharsets.UTF_8);

        LOGGER.info(
                "Successfully read file from S3. bucket={}, size={} bytes",
                bucketName,
                response.asByteArray().length);

        return content;
    }

    public long getObjectSize(String bucketName, String objectKey) {
        return s3Client.headObject(HeadObjectRequest.builder()
                        .bucket(bucketName)
                        .key(objectKey)
                        .build())
                .contentLength();
    }

    public InputStream openObject(String bucketName, String objectKey) {
        return s3Client.getObject(GetObjectRequest.builder()
                .bucket(bucketName)
                .key(objectKey)
                .build());
    }
}