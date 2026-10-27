package com.scholarmba.robotrunner.controller;

import com.scholarmba.robotrunner.service.ResourceVerificationUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

class RunnerExceptionHandlerTest {
    @Test void physicalVerificationFailureRemainsStructuredHttp503() {
        var response = new RunnerExceptionHandler().verificationUnavailable(
                new ResourceVerificationUnavailableException("docker_container", "docker_storage_exhausted",
                        "Docker resource verification container exited unsuccessfully", null, 125));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).containsEntry("code", "VERIFICATION_UNAVAILABLE");
        assertThat(response.getBody()).doesNotContainValue("docker_storage_exhausted");
    }
}
