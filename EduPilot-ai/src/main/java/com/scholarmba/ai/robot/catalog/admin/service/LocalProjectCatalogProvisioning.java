package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Set;
import java.util.UUID;

/** Durable, resumable local orchestration. Only projects initialized by the standard provisioner are retried. */
@Component
@Profile("local")
@EnableScheduling
@ConditionalOnProperty(name = "edupilot.local.catalog-preparation.enabled", havingValue = "true")
public class LocalProjectCatalogProvisioning {
    private final JdbcTemplate jdbc;
    private final LocalDemoCatalogPreparationService preparation;
    private final ProjectRobotCatalogService catalogs;

    public LocalProjectCatalogProvisioning(JdbcTemplate jdbc, LocalDemoCatalogPreparationService preparation,
                                           ProjectRobotCatalogService catalogs, Environment environment) {
        Set<String> profiles = Set.of(environment.getActiveProfiles());
        if (!profiles.contains("local") || !Set.of("local", "test").containsAll(profiles))
            throw new IllegalStateException("CATALOG_PROVISIONING_LOCAL_ONLY");
        this.jdbc = jdbc; this.preparation = preparation; this.catalogs = catalogs;
    }

    @TransactionalEventListener
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void created(StandardRobotCatalogProvisioning.Requested event) { maintain(event.projectId()); }

    @Scheduled(initialDelayString = "${edupilot.local.catalog-provisioning.initial-delay-ms:30000}",
            fixedDelayString = "${edupilot.local.catalog-provisioning.interval-ms:60000}")
    public void resume() {
        for (UUID project : jdbc.queryForList("""
                SELECT provisioning.project_id FROM edupilot_test.test_project_robot_provisioning provisioning
                JOIN edupilot_test.test_project project ON project.id=provisioning.project_id
                WHERE project.active AND provisioning.state <> 'REVIEW_REQUIRED'
                ORDER BY provisioning.updated_at
                """, UUID.class)) maintain(project);
    }

    public void maintain(UUID project) {
        try {
            jdbc.execute((ConnectionCallback<Void>) connection -> {
                String lock = "edupilot:catalog-maintenance:" + project;
                try (var statement = connection.prepareStatement("SELECT pg_try_advisory_lock(hashtext(?))")) {
                    statement.setString(1, lock);
                    try (var result = statement.executeQuery()) {
                        if (!result.next() || !result.getBoolean(1)) return null;
                    }
                }
                try { prepare(project); }
                finally {
                    try (var statement = connection.prepareStatement("SELECT pg_advisory_unlock(hashtext(?))")) {
                        statement.setString(1, lock); statement.execute();
                    }
                }
                return null;
            });
        } catch (RuntimeException failure) {
            // No exception message/remote response is logged (may contain configuration or credentials).
            LoggerFactory.getLogger(getClass()).warn("Robot catalogue provisioning failed: project={} exceptionType={}",
                    project, failure.getClass().getSimpleName());
            try { state(project, "BLOCKED", "CATALOG_PROVISIONING_TECHNICAL_FAILURE"); }
            catch (RuntimeException unavailableDatabase) {
                LoggerFactory.getLogger(getClass()).warn("Robot catalogue provisioning state unavailable: project={}", project);
            }
        }
    }

    private void prepare(UUID project) {
        var versions = jdbc.queryForList("""
                SELECT p.configuration_version AS current_version, provisioning.configuration_version AS initial_version
                FROM edupilot_test.test_project p JOIN edupilot_test.test_project_robot_provisioning provisioning
                ON provisioning.project_id=p.id WHERE p.id=?
                """, project);
        if (versions.isEmpty()) return;
        var version = versions.getFirst();
        if (!version.get("current_version").equals(version.get("initial_version"))) {
            state(project, "REVIEW_REQUIRED", "CATALOG_CONFIGURATION_CHANGED"); return;
        }
        try {
            catalogs.loadRequiredForGeneration(project);
            state(project, "READY", null); return;
        } catch (ProjectRobotCatalogUnavailableException refused) {
            String status = refused.catalogEligibilityStatus();
            // Invalid/tampered proofs and manifests are never repaired silently.
            if (Set.of("CATALOG_ATTESTATION_INVALID", "CATALOG_MANIFEST_MISMATCH", "CATALOG_PHYSICAL_PROOF_MISMATCH",
                    "CATALOG_PROJECT_MISMATCH").contains(String.valueOf(status))) {
                state(project, "REVIEW_REQUIRED", status); return;
            }
        }
        var result = preparation.prepareConfiguredProject(project);
        state(project, StandardRobotCatalogProvisioning.resultState(result), result.blockedCode());
    }

    private void state(UUID project, String state, String diagnostic) {
        jdbc.update("""
                UPDATE edupilot_test.test_project_robot_provisioning
                SET state=?, diagnostic=?, updated_at=CURRENT_TIMESTAMP WHERE project_id=?
                """, state, diagnostic, project);
    }
}
