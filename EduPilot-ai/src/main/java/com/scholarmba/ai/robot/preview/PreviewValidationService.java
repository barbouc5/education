package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminWriteRepository;
import com.scholarmba.ai.robot.catalog.project.*;
import com.scholarmba.ai.robot.specification.*;
import org.springframework.stereotype.Service;
import java.util.UUID;

@Service
public class PreviewValidationService {
    private final RobotCatalogAdminWriteRepository locks;
    private final RobotPlanPreviewRepository previews;
    private final TestProjectRepository projects;
    private final ProjectRobotCatalogService catalogs;
    private final BusinessUnderstandingValidator validator;
    private final BusinessToRobotMappingService mapper;
    private final DeterministicRobotPlanAssembler assembler;
    private final PreviewCodec codec;

    public PreviewValidationService(RobotCatalogAdminWriteRepository locks, RobotPlanPreviewRepository previews,
            TestProjectRepository projects, ProjectRobotCatalogService catalogs, BusinessUnderstandingValidator validator,
            BusinessToRobotMappingService mapper, DeterministicRobotPlanAssembler assembler, PreviewCodec codec) {
        this.locks = locks; this.previews = previews; this.projects = projects; this.catalogs = catalogs;
        this.validator = validator; this.mapper = mapper; this.assembler = assembler; this.codec = codec;
    }

    private DesignCatalogService designCatalogs;

    @org.springframework.beans.factory.annotation.Autowired
    public void setDesignCatalogs(DesignCatalogService designCatalogs) { this.designCatalogs = designCatalogs; }

    public ProjectRobotCatalogSnapshot designCatalog(UUID projectId) { return designCatalogs.loadRequiredForDesign(projectId); }

    public void lock(UUID projectId) {
        if (locks.lockProjectVersion(projectId).isEmpty()) throw new PreviewException(404, "PROJECT_NOT_FOUND");
        if (!projects.findById(projectId).orElseThrow().active()) throw new PreviewException(409, "PROJECT_INACTIVE");
        previews.lockResources(projectId);
    }

    public ProjectRobotCatalogSnapshot catalog(UUID projectId) { return catalogs.loadRequiredForGeneration(projectId); }

    public void validate(PreviewEvidence evidence, ProjectRobotCatalogSnapshot catalog) {
        if (evidence.certificationHash() == null || !evidence.certificationHash().matches("[0-9a-f]{64}"))
            throw new PreviewException(409, "PREVIEW_CERTIFICATION_MISSING");
        var assembly = evidence.assembly();
        if (evidence.schemaVersion() != 1 || assembly == null || assembly.status() != RobotPlanAssemblyStatus.ASSEMBLED)
            throw new PreviewException(409, "PREVIEW_NOT_ASSEMBLED");
        if (!evidence.projectId().equals(catalog.projectId()) || !evidence.projectId().equals(assembly.projectId()))
            throw new PreviewException(409, "PREVIEW_PROJECT_MISMATCH");
        if (assembly.catalogConfigurationVersion() != catalog.configurationVersion()
                || !RobotCapabilityRegistry.REGISTRY_VERSION.equals(assembly.registryVersion())
                || !BusinessToRobotMappingService.RULESET_VERSION.equals(assembly.mappingRulesetVersion()))
            throw new PreviewException(409, "PREVIEW_VERSION_MISMATCH");
        if (!codec.hash(catalog).equals(evidence.catalogHash())) throw new PreviewException(409, "PREVIEW_CATALOG_CHANGED");
        var validation = validator.validate(evidence.understanding(), evidence.businessRequest());
        if (!validation.complete() || !validation.equals(evidence.validation()))
            throw new PreviewException(409, "PREVIEW_UNDERSTANDING_INVALID");
        // Rebuild using a fresh coherent snapshot, rather than persisted Java object identity.
        var mapping = mapper.map(evidence.understanding(), catalog, validation.status());
        var rebuilt = assembler.assemble(evidence.understanding(), validation, mapping, catalog);
        if (!rebuilt.equals(assembly)) throw new PreviewException(409, "PREVIEW_PLAN_OR_TRACE_INVALID");
    }
}
