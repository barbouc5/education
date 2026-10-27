package com.scholarmba.ai.robot.scenario.preparation;

import com.scholarmba.ai.robot.dto.RobotScenarioErrorResponse;
import com.scholarmba.ai.robot.preview.PreviewException;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes = {ScenarioPreparationController.class, com.scholarmba.ai.robot.scenario.publication.ScenarioPublicationController.class})
public class ScenarioPreparationExceptionHandler {
    @ExceptionHandler(PreviewException.class)
    ResponseEntity<RobotScenarioErrorResponse> domain(PreviewException e) {
        return ResponseEntity.status(e.status()).body(new RobotScenarioErrorResponse(e.code(), "Operation de validation/preparation refusee"));
    }
    @ExceptionHandler(ProjectRobotCatalogUnavailableException.class)
    ResponseEntity<RobotScenarioErrorResponse> catalog(ProjectRobotCatalogUnavailableException e) {
        return ResponseEntity.status(409).body(new RobotScenarioErrorResponse("PROJECT_ROBOT_CATALOG_UNAVAILABLE", "Catalogue indisponible pour cette opération", e.catalogEligibilityStatus()));
    }
    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<RobotScenarioErrorResponse> conflict() {
        return ResponseEntity.status(409).body(new RobotScenarioErrorResponse("SCENARIO_PREPARATION_CONFLICT", "Conflit de validation ou preparation"));
    }
}
