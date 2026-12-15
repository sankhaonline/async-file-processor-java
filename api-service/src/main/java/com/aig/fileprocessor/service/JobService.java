package com.aig.fileprocessor.service;

import com.aig.fileprocessor.dto.JobResponse;

public interface JobService {

    JobResponse getJob(String jobId);
}