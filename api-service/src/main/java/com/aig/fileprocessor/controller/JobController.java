package com.aig.fileprocessor.controller;

import com.aig.fileprocessor.dto.JobResponse;
import com.aig.fileprocessor.service.JobService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/jobs")
public class JobController {

    private final JobService service;

    public JobController(JobService service) {
        this.service = service;
    }

    @GetMapping("/{jobId}")
    public JobResponse getJob(
            @PathVariable String jobId
    ) {
        return service.getJob(jobId);
    }
}