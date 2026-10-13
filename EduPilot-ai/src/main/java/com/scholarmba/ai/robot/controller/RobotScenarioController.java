package com.scholarmba.ai.robot.controller;

import com.scholarmba.ai.robot.dto.GenerateRobotScenarioRequest;
import com.scholarmba.ai.robot.dto.GenerateRobotScenarioResponse;
import com.scholarmba.ai.robot.model.RobotScenarioGenerationResult;
import com.scholarmba.ai.robot.service.RobotScenarioGenerationService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/robot-scenarios")
public class RobotScenarioController {

    private final RobotScenarioGenerationService generationService;

    public RobotScenarioController(RobotScenarioGenerationService generationService) {
        this.generationService = generationService;
    }

    @PostMapping(
            path = "/generate",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public GenerateRobotScenarioResponse generate(@RequestBody GenerateRobotScenarioRequest request) {
        RobotScenarioGenerationResult result = generationService.generate(request.getScenario());
        return GenerateRobotScenarioResponse.from(result);
    }
}
