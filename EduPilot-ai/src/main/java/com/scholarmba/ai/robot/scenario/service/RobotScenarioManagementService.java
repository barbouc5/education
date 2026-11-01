package com.scholarmba.ai.robot.scenario.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.model.GeneratedRobotScenario;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.service.RobotFileGenerator;
import com.scholarmba.ai.robot.service.RobotPlanParser;
import com.scholarmba.ai.robot.service.RobotSuiteStorage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Phase 5.3 API service. Existing generate-and-publish flow is deliberately independent. */
@Service
public class RobotScenarioManagementService {
    private final RobotScenarioPersistenceRepository scenarios;
    private final TestProjectRepository projects;
    private final ProjectRobotCatalogService catalogs;
    private final RobotPlanParser plans;
    private final RobotFileGenerator files;
    private final RobotSuiteStorage storage;
    private final ObjectMapper json;
    private com.scholarmba.ai.robot.scenario.publication.ScenarioPublicationService deterministicPublication;

    @org.springframework.beans.factory.annotation.Autowired
    public void setDeterministicPublication(com.scholarmba.ai.robot.scenario.publication.ScenarioPublicationService service) {
        this.deterministicPublication = service;
    }

    private com.scholarmba.ai.cleanup.DeletionService deletion;

    @org.springframework.beans.factory.annotation.Autowired
    public void setDeletion(com.scholarmba.ai.cleanup.DeletionService deletion) { this.deletion = deletion; }

    public RobotScenarioManagementService(RobotScenarioPersistenceRepository scenarios, TestProjectRepository projects,
                                          ProjectRobotCatalogService catalogs, RobotPlanParser plans,
                                          RobotFileGenerator files, RobotSuiteStorage storage, ObjectMapper json) {
        this.scenarios = scenarios; this.projects = projects; this.catalogs = catalogs; this.plans = plans;
        this.files = files; this.storage = storage; this.json = json;
    }

    @Transactional
    public StoredRobotScenario create(UUID projectId, String name, String description, String planJson) {
        requireActiveProject(projectId);
        ProjectRobotCatalogSnapshot catalog = catalogs.loadRequiredForGeneration(projectId);
        StoredRobotScenario scenario = scenarios.createScenario(UUID.randomUUID(), projectId, name.trim(), null);
        createVersionInternal(scenario, null, description, planJson, catalog);
        return scenario;
    }

    @Transactional(readOnly = true)
    public List<StoredRobotScenario> list(UUID projectId) {
        requireProject(projectId);
        return scenarios.listScenarios(projectId);
    }

    @Transactional(readOnly = true)
    public StoredRobotScenario get(UUID projectId, UUID scenarioId) {
        requireProject(projectId);
        return scenario(projectId, scenarioId);
    }

    @Transactional(readOnly = true)
    public List<StoredRobotScenarioVersion> versions(UUID projectId, UUID scenarioId) {
        scenario(projectId, scenarioId);
        return scenarios.listVersions(projectId, scenarioId);
    }

    @Transactional(readOnly = true)
    public StoredRobotScenarioVersion version(UUID projectId, UUID scenarioId, UUID versionId) {
        StoredRobotScenarioVersion version = scenarios.findVersionById(projectId, versionId)
                .orElseThrow(() -> error("SCENARIO_VERSION_NOT_FOUND", "Version de scénario introuvable"));
        if (!version.scenarioId().equals(scenarioId)) throw error("SCENARIO_VERSION_NOT_FOUND", "Version de scénario introuvable");
        return version;
    }

    @Transactional
    public StoredRobotScenarioVersion createVersion(UUID projectId, UUID scenarioId, UUID baseVersionId,
                                                    String description, String planJson) {
        StoredRobotScenario scenario = scenario(projectId, scenarioId);
        if (scenario.status() != RobotScenarioStatus.ACTIVE) throw error("SCENARIO_ARCHIVED", "Le scénario est archivé");
        StoredRobotScenarioVersion base = version(projectId, scenarioId, baseVersionId);
        ProjectRobotCatalogSnapshot catalog = catalogs.loadRequiredForGeneration(projectId);
        if (base.catalogConfigurationVersion() != catalog.configurationVersion()) {
            throw error("SCENARIO_CATALOG_VERSION_STALE", "La version source utilise un catalogue obsolète");
        }
        return createVersionInternal(scenario, base, description, planJson, catalog);
    }

    /** No database transaction surrounds storage I/O. An orphaned suite is safe; a published row is never false. */
    public StoredRobotScenarioVersion publish(UUID projectId, UUID scenarioId, UUID versionId) {
        if (scenarios.hasDeterministicProvenance(projectId, versionId)) {
            if (deterministicPublication == null) throw new IllegalStateException("Service de publication non configure");
            return deterministicPublication.publish(projectId, scenarioId, versionId);
        }
        scenarios.requireActiveScenario(projectId, scenarioId);
        StoredRobotScenarioVersion stored = version(projectId, scenarioId, versionId);
        if (stored.publicationStatus() == RobotScenarioVersionPublicationStatus.PUBLISHED) return stored;
        if (stored.robotSource() == null || stored.robotSourceSha256() == null)
            throw error("SCENARIO_DRAFT_SOURCE_NOT_GENERATED", "La publication de ce DRAFT sans source Robot n'est pas disponible");
        ProjectRobotCatalogSnapshot catalog = catalogs.loadRequiredForGeneration(projectId);
        if (stored.catalogConfigurationVersion() != catalog.configurationVersion()) {
            throw error("SCENARIO_CATALOG_VERSION_STALE", "Le catalogue a changé depuis la création de la version");
        }
        RobotPlan plan = plans.parse(stored.robotPlanJson());
        GeneratedRobotScenario generated = files.generate(plan, catalog);
        if (!generated.robotSource().equals(stored.robotSource()) || !sha256(generated.robotSource()).equals(stored.robotSourceSha256())) {
            throw error("SCENARIO_SOURCE_INTEGRITY_INVALID", "La source Robot enregistrée ne correspond pas au plan validé");
        }
        String opaqueName = "scenario-" + stored.id().toString().replace("-", "") + ".robot";
        try {
            var published = storage.publish(new GeneratedRobotScenario(opaqueName, stored.robotSource()));
            return scenarios.markPublishedWhileActive(projectId, versionId, published.artifactReference(), Instant.now())
                    .orElseThrow(() -> error("SCENARIO_PUBLICATION_CONFLICT", "La version a été publiée concurremment"));
        } catch (com.scholarmba.ai.robot.preview.PreviewException exception) {
            throw exception;
        } catch (RobotScenarioManagementException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw error("SCENARIO_PUBLICATION_FAILED", "Publication physique Robot impossible");
        }
    }

    @Transactional
    public StoredRobotScenario archive(UUID projectId, UUID scenarioId) {
        if (deletion == null) throw new IllegalStateException("Politique d'archivage non configurée");
        var options = deletion.options(new com.scholarmba.ai.cleanup.DeletionService.Key(projectId,
                com.scholarmba.ai.cleanup.DeletionService.Target.SCENARIO, null, scenarioId));
        if (scenario(projectId, scenarioId).status() == RobotScenarioStatus.ARCHIVED) return scenario(projectId, scenarioId);
        if (!options.archivable()) throw error("SCENARIO_ARCHIVE_CONFLICT", "Ce brouillon peut être supprimé définitivement ; aucun élément protégé ne nécessite son archivage.");
        return scenarios.archiveScenario(projectId, scenarioId)
                .orElseGet(() -> scenario(projectId, scenarioId));
    }

    private StoredRobotScenarioVersion createVersionInternal(StoredRobotScenario scenario, StoredRobotScenarioVersion base,
                                                             String description, String planJson,
                                                             ProjectRobotCatalogSnapshot catalog) {
        RobotPlan plan = plans.parse(planJson);
        GeneratedRobotScenario generated = files.generate(plan, catalog);
        String canonicalPlan = canonical(plan);
        return scenarios.createNextVersion(UUID.randomUUID(), scenario.id(), scenario.projectId(), description.trim(),
                canonicalPlan, generated.robotSource(), sha256(generated.robotSource()), catalog.configurationVersion());
    }

    private void requireProject(UUID projectId) {
        if (projects.findById(projectId).isEmpty()) throw new ProjectNotFoundException();
    }
    private void requireActiveProject(UUID projectId) {
        var project = projects.findById(projectId).orElseThrow(ProjectNotFoundException::new);
        if (!project.active()) throw error("PROJECT_INACTIVE", "Le projet est inactif");
    }
    private StoredRobotScenario scenario(UUID projectId, UUID scenarioId) {
        return scenarios.findScenario(projectId, scenarioId)
                .orElseThrow(() -> error("SCENARIO_NOT_FOUND", "Scénario introuvable"));
    }
    private String canonical(RobotPlan plan) {
        try { return json.writeValueAsString(plan); }
        catch (JsonProcessingException e) { throw error("SCENARIO_PLAN_SERIALIZATION_FAILED", "Plan Robot non sérialisable"); }
    }
    private static String sha256(String source) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 indisponible", e); }
    }
    private static RobotScenarioManagementException error(String code, String message) {
        return new RobotScenarioManagementException(code, message);
    }
}
