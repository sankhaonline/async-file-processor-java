package com.aig.fileprocessor.controller;

import com.aig.fileprocessor.dto.JobResponse;
import com.aig.fileprocessor.service.JobService;
import com.aig.fileprocessor.security.AuthenticatedOwner;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/jobs")
public class JobController {

    private final JobService service;
    private final AuthenticatedOwner authenticatedOwner;

    @Autowired
    public JobController(JobService service, AuthenticatedOwner authenticatedOwner) {
        this.service = service;
        this.authenticatedOwner = authenticatedOwner;
    }

    JobController(JobService service) {
        this(service, new AuthenticatedOwner());
    }

    public JobResponse getJob(String jobId) {
        return service.getJob(jobId);
    }

    @GetMapping("/{jobId}")
    public JobResponse getJob(
            @PathVariable String jobId,
            @AuthenticationPrincipal Jwt jwt
    ) {
        return service.getJob(jobId, authenticatedOwner.ownerId(jwt));
    }
}