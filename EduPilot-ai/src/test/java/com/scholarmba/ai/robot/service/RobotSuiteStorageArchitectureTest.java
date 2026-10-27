package com.scholarmba.ai.robot.service;

import com.scholarmba.ai.robot.model.PublishedRobotSuite;
import com.scholarmba.ai.robot.scenario.execution.VersionedRobotExecutionService;
import com.scholarmba.ai.robot.scenario.publication.ScenarioPublicationService;
import com.scholarmba.ai.robot.scenario.service.RobotScenarioManagementService;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RobotSuiteStorageArchitectureTest {

    @Test
    void businessServicesDependOnTheStoragePort() {
        for (Class<?> service : List.of(ScenarioPublicationService.class, RobotScenarioManagementService.class,
                RobotScenarioGenerationService.class, VersionedRobotExecutionService.class)) {
            assertThat(service.getDeclaredFields())
                    .anyMatch(field -> field.getType().equals(RobotSuiteStorage.class))
                    .noneMatch(field -> field.getType().equals(RobotSuitePublisher.class));
        }
        assertThat(RobotSuiteStorage.class).isAssignableFrom(RobotSuitePublisher.class);
    }

    @Test
    void storagePortAndReceiptDoNotExposePhysicalPaths() {
        assertThat(RobotSuiteStorage.class.getMethods())
                .noneMatch(method -> method.getReturnType().equals(Path.class)
                        || List.of(method.getParameterTypes()).contains(Path.class));
        assertThat(PublishedRobotSuite.class.getRecordComponents())
                .noneMatch(component -> component.getType().equals(Path.class));
    }
}
