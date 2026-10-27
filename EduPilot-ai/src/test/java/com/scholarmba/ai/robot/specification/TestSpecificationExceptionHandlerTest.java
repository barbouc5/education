package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

class TestSpecificationExceptionHandlerTest {
    private final TestSpecificationExceptionHandler handler = new TestSpecificationExceptionHandler();

    @Test
    void preservesHistoricalConflictContractAndAddsEligibilityDiagnostic() {
        var response = handler.catalog(new ProjectRobotCatalogUnavailableException(
                "Détail interne non exposé", "CATALOG_MANIFEST_MISMATCH"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("PROJECT_ROBOT_CATALOG_UNAVAILABLE");
        assertThat(response.getBody().message()).isEqualTo("Le catalogue Robot du projet est indisponible");
        assertThat(response.getBody().catalogEligibilityStatus()).isEqualTo("CATALOG_MANIFEST_MISMATCH");
    }

    @Test
    void keepsEligibilityDiagnosticAbsentForHistoricalException() {
        var response = handler.catalog(new ProjectRobotCatalogUnavailableException("Catalogue absent"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("PROJECT_ROBOT_CATALOG_UNAVAILABLE");
        assertThat(response.getBody().catalogEligibilityStatus()).isNull();
    }
}
