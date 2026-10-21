package com.scholarmba.robotrunner.controller;

import com.scholarmba.robotrunner.model.ResourceVerificationReport;
import com.scholarmba.robotrunner.model.ResourceVerificationRequest;
import com.scholarmba.robotrunner.service.ResourceVerificationService;
import com.scholarmba.robotrunner.service.ResourceCertificationService;
import com.scholarmba.robotrunner.model.ResourceCertificationRequest;
import com.scholarmba.robotrunner.model.ResourceCertificationResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/resource-verifications")
public class ResourceVerificationController {
    private final ResourceVerificationService service;
    private final ResourceCertificationService certification;
    public ResourceVerificationController(ResourceVerificationService service, ResourceCertificationService certification) { this.service = service; this.certification = certification; }
    @PostMapping ResourceVerificationReport verify(@Valid @RequestBody ResourceVerificationRequest request) { return service.verify(request); }
}
