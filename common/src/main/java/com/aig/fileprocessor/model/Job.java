package com.aig.fileprocessor.model;

import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbAttribute;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSortKey;

import java.time.Instant;

@DynamoDbBean
public class Job {

    private String pk;
    private String sk;

    private String jobId;
    private String fileName;

    private String correlationId;

    private String idempotencyKey;

    private String ownerId;

    private String multipartUploadId;

    private JobStatus status;

    private String errorMessage;

    private String resultJson;

    private Instant createdAt;

    private Instant updatedAt;

    private Integer retryCount;

    private Long fileSizeBytes;

    private Long processingLeaseUntilEpochSeconds;

    private Long uploadReservationUntilEpochSeconds;

    private Long expiresAtEpochSeconds;

    public Job() {
    }

    /**
     * Single-table partition key:
     * JOB#{jobId}
     */
    @DynamoDbAttribute("PK")
    @DynamoDbPartitionKey
    public String getPk() {
        return pk;
    }

    public void setPk(String pk) {
        this.pk = pk;
    }

    /**
     * Single-table sort key:
     * METADATA
     */
    @DynamoDbAttribute("SK")
    @DynamoDbSortKey
    public String getSk() {
        return sk;
    }

    public void setSk(String sk) {
        this.sk = sk;
    }

    public String getJobId() {
        return jobId;
    }

    public void setJobId(String jobId) {
        this.jobId = jobId;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(
            String idempotencyKey) {

        this.idempotencyKey = idempotencyKey;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }

    public String getMultipartUploadId() {
        return multipartUploadId;
    }

    public void setMultipartUploadId(String multipartUploadId) {
        this.multipartUploadId = multipartUploadId;
    }

    public JobStatus getStatus() {
        return status;
    }

    public void setStatus(JobStatus status) {
        this.status = status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public String getResultJson() {
        return resultJson;
    }

    public void setResultJson(String resultJson) {
        this.resultJson = resultJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(
            Instant createdAt) {

        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(
            Instant updatedAt) {

        this.updatedAt = updatedAt;
    }

    public Integer getRetryCount() {
        return retryCount;
    }

    public void setRetryCount(Integer retryCount) {
        this.retryCount = retryCount;
    }

    public Long getFileSizeBytes() {
        return fileSizeBytes;
    }

    public void setFileSizeBytes(Long fileSizeBytes) {
        this.fileSizeBytes = fileSizeBytes;
    }

    public Long getProcessingLeaseUntilEpochSeconds() {
        return processingLeaseUntilEpochSeconds;
    }

    public void setProcessingLeaseUntilEpochSeconds(
            Long processingLeaseUntilEpochSeconds) {
        this.processingLeaseUntilEpochSeconds =
                processingLeaseUntilEpochSeconds;
    }

    public Long getExpiresAtEpochSeconds() {
        return expiresAtEpochSeconds;
    }

    public Long getUploadReservationUntilEpochSeconds() {
        return uploadReservationUntilEpochSeconds;
    }

    public void setUploadReservationUntilEpochSeconds(Long deadline) {
        this.uploadReservationUntilEpochSeconds = deadline;
    }

    public void setExpiresAtEpochSeconds(Long expiresAtEpochSeconds) {
        this.expiresAtEpochSeconds = expiresAtEpochSeconds;
    }

    /**
     * Factory method used by UploadService.
     */
    public static Job create(
            String jobId,
            String fileName,
            String correlationId,
            String idempotencyKey,
            long fileSizeBytes) {
        return create(jobId, fileName, correlationId, idempotencyKey, null, fileSizeBytes);
    }

    public static Job create(
            String jobId,
            String fileName,
            String correlationId,
            String idempotencyKey,
            String ownerId,
            long fileSizeBytes) {

        Job job = new Job();

        job.setPk("JOB#" + jobId);
        job.setSk("METADATA");

        job.setJobId(jobId);
        job.setFileName(fileName);

        job.setCorrelationId(correlationId);

        job.setIdempotencyKey(
                idempotencyKey);
        job.setOwnerId(ownerId);

        job.setRetryCount(0);
        job.setFileSizeBytes(fileSizeBytes);

        job.setStatus(JobStatus.PENDING);

        Instant now = Instant.now();

        job.setCreatedAt(now);
        job.setUpdatedAt(now);

        return job;
    }

    @Override
    public String toString() {

        return "Job{" +
                "pk='" + pk + '\'' +
                ", sk='" + sk + '\'' +
                ", jobId='" + jobId + '\'' +
                ", fileName='" + fileName + '\'' +
                ", correlationId='" + correlationId + '\'' +
                ", ownerId='" + ownerId + '\'' +
                ", status=" + status +
                ", errorMessage='" + errorMessage + '\'' +
                ", resultJson='" + resultJson + '\'' +
                ", createdAt='" + createdAt + '\'' +
                ", updatedAt='" + updatedAt + '\'' +
                ", retryCount=" + retryCount +
                ", expiresAtEpochSeconds=" + expiresAtEpochSeconds +
                '}';
    }
}