package com.scholarmba.robotrunner.service;

import com.scholarmba.robotrunner.docker.DockerResourceVerifier;
import com.scholarmba.robotrunner.model.ResourceVerificationReport;
import com.scholarmba.robotrunner.model.ResourceVerificationRequest;
import org.springframework.stereotype.Service;

@Service
public class ResourceVerificationService {
    private final DockerResourceVerifier verifier;
    public ResourceVerificationService(DockerResourceVerifier verifier) { this.verifier = verifier; }
    public ResourceVerificationReport verify(ResourceVerificationRequest request) { return verifier.verify(request); }
}
