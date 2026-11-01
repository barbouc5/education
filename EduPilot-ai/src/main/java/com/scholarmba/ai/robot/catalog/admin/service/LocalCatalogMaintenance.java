package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.LoggerFactory;
import java.util.Set;
import java.util.UUID;

/** Local orchestration of the existing V4 workflow, never a second verifier. */
@Component
@Profile("local")
@EnableScheduling
@ConditionalOnProperty(name = "edupilot.local.catalog-maintenance.enabled", havingValue = "true")
public class LocalCatalogMaintenance {
    private final ProjectRobotCatalogService catalog;
    private final LocalDemoCatalogPreparationService preparation;
    private final JdbcTemplate jdbc;
    private final CertificationRepository certifications;
    private final UUID project;
    public LocalCatalogMaintenance(ProjectRobotCatalogService catalog, LocalDemoCatalogPreparationService preparation,
                                   JdbcTemplate jdbc, CertificationRepository certifications, Environment env) {
        Set<String> profiles = Set.of(env.getActiveProfiles());
        if (!profiles.contains("local") || !Set.of("local", "test").containsAll(profiles))
            throw new IllegalStateException("CATALOG_MAINTENANCE_LOCAL_ONLY");
        this.catalog = catalog; this.preparation = preparation; this.jdbc = jdbc;
        this.certifications = certifications;
        project = UUID.fromString(env.getProperty("edupilot.local.catalog-preparation.demo-project-id",
                "00000000-0000-0000-0000-000000000001"));
    }

    @Scheduled(initialDelayString = "${edupilot.local.catalog-maintenance.initial-delay-ms:10000}",
            fixedDelayString = "${edupilot.local.catalog-maintenance.interval-ms:3600000}")
    public void scheduledCheck() {
        try {
            // Session lock held on this very connection for the entire physical operation.
            jdbc.execute((ConnectionCallback<Void>) connection -> {
                try (var statement = connection.prepareStatement("SELECT pg_try_advisory_lock(hashtext(?))")) {
                    statement.setString(1, "edupilot:catalog-maintenance:" + project);
                    try (var result = statement.executeQuery()) {
                        if (!result.next() || !result.getBoolean(1)) return null;
                    }
                }
                try {
                    LoggerFactory.getLogger(getClass()).info("Local catalogue maintenance: project={} result={}", project, maintain());
                } finally {
                    try (var statement = connection.prepareStatement("SELECT pg_advisory_unlock(hashtext(?))")) {
                        statement.setString(1, "edupilot:catalog-maintenance:" + project);
                        statement.execute();
                    }
                }
                return null;
            });
        } catch (RuntimeException failure) {
            LoggerFactory.getLogger(getClass()).warn("Local catalogue maintenance failed: project={} exceptionType={}",
                    project, failure.getClass().getSimpleName());
        }
    }

    public String maintain() {
        try {
            catalog.loadRequiredForGeneration(project);
            return "REUSED";
        } catch (ProjectRobotCatalogUnavailableException refused) {
            // Incompatible versions, invalid signatures/proofs and inactive profiles require review.
            String reason = String.valueOf(refused.catalogEligibilityStatus());
            boolean firstCertification = certifications.findLatest(project).isEmpty()
                    && Set.of("CATALOG_VALIDATION_MISSING", "CATALOG_ACTIVATION_MISSING", "CATALOG_CERTIFICATION_MISSING")
                    .contains(reason);
            if (!firstCertification && !reason.equals("CATALOG_CERTIFICATION_EXPIRED"))
                return "REVIEW_REQUIRED";
        }
        var result = preparation.prepare(project);
        if (!"READY".equals(result.status())) return "PHYSICAL_CERTIFICATION_BLOCKED";
        catalog.loadRequiredForGeneration(project); // No success without the ordinary V4 admission gate.
        return "CERTIFIED";
    }
}
