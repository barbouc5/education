package com.scholarmba.ai.robot.specification;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/test-projects/{projectId}/test-specifications")
public class TestSpecificationController {
    private final TestSpecificationAnalysisService service;
    public TestSpecificationController(TestSpecificationAnalysisService service) { this.service = service; }
    @PostMapping("/analyze")
    public TestSpecificationResponse analyze(@PathVariable UUID projectId, @Valid @RequestBody AnalyzeRequest request) {
        return service.analyze(projectId, request.businessRequest());
    }
    public record AnalyzeRequest(@NotBlank @Size(max = 4000) String businessRequest) { }
}
