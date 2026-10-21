package com.scholarmba.robotrunner.controller;

import com.scholarmba.robotrunner.model.ResourceCertificationRequest;
import com.scholarmba.robotrunner.model.ResourceCertificationResponse;
import com.scholarmba.robotrunner.service.ResourceCertificationService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/resource-certifications")
public class ResourceCertificationController {
    private final ResourceCertificationService service;
    public ResourceCertificationController(ResourceCertificationService service) { this.service = service; }
    @PostMapping ResourceCertificationResponse certify(@Valid @RequestBody ResourceCertificationRequest request) { return service.certify(request); }
}
