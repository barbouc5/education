package com.scholarmba.ai.robot.controller;

import com.scholarmba.ai.robot.dto.GenerateRobotScenarioRequest;
import com.scholarmba.ai.robot.dto.GenerateRobotScenarioResponse;
import com.scholarmba.ai.robot.model.RobotScenarioGenerationResult;
import com.scholarmba.ai.robot.service.RobotScenarioGenerationService;
import com.scholarmba.ai.project.service.TestProjectService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/robot-scenarios")
public class RobotScenarioController {

    private final RobotScenarioGenerationService generationService;
    private final TestProjectService projectService;

    public RobotScenarioController(RobotScenarioGenerationService generationService, TestProjectService projectService) {
        this.generationService = generationService;
        this.projectService = projectService;
    }

    @PostMapping(
            path = "/generate",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public GenerateRobotScenarioResponse generate(@RequestBody GenerateRobotScenarioRequest request) {
        TestProjectService.ProjectEnvironmentContext context = projectService.resolveContext(
                request.getProjectId(), request.getEnvironmentId(), true
        );
        projectService.requireLocalPermission(context.project().id(), com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.CREATE_DRAFT);
        RobotScenarioGenerationResult result = generationService.generate(request.getScenario(), context.project().id());
        return GenerateRobotScenarioResponse.from(result, context.project().id(), context.environment().id(),
                result.configurationVersion());
    }
}
