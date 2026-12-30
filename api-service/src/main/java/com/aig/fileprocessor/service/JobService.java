package com.aig.fileprocessor.service;

import com.aig.fileprocessor.dto.JobResponse;

public interface JobService {
    default JobResponse getJob(String jobId) {
        return getJob(jobId, "legacy");
    }

    JobResponse getJob(String jobId, String ownerId);
}