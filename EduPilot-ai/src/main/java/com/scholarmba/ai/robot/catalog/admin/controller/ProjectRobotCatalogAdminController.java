package com.scholarmba.ai.robot.catalog.admin.controller;

import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogEligibilityResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.ProjectRobotCatalogAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotKeywordAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotResourceAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogMutationResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationMutationResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotCatalogStatusRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotKeywordRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotProfileRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotResourceAssociationRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.VersionedCatalogRequest;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminService;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminReadService;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogValidationService;
import com.scholarmba.ai.robot.catalog.certification.RobotCatalogCertificationService;
import com.scholarmba.ai.robot.catalog.certification.RobotCatalogPhysicalProofService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/test-projects/{projectId}/robot-catalog")
public class ProjectRobotCatalogAdminController {
    private final ProjectRobotCatalogAdminReadService readService;
    private final ProjectRobotCatalogValidationService validationService;
    private final ProjectRobotCatalogAdminService adminService;
    private final RobotCatalogCertificationService certificationService;
    private final RobotCatalogPhysicalProofService physicalProofService;
    private final ProjectRobotCatalogService generationCatalog;
    private final com.scholarmba.ai.robot.catalog.admin.service.StandardRobotCatalogProvisioning provisioning;

    public ProjectRobotCatalogAdminController(ProjectRobotCatalogAdminReadService readService,
                                              ProjectRobotCatalogValidationService validationService,
                                              ProjectRobotCatalogAdminService adminService, RobotCatalogCertificationService certificationService,
                                              RobotCatalogPhysicalProofService physicalProofService,
                                              ProjectRobotCatalogService generationCatalog) {
        this(readService, validationService, adminService, certificationService, physicalProofService, generationCatalog, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ProjectRobotCatalogAdminController(ProjectRobotCatalogAdminReadService readService,
            ProjectRobotCatalogValidationService validationService, ProjectRobotCatalogAdminService adminService,
            RobotCatalogCertificationService certificationService, RobotCatalogPhysicalProofService physicalProofService,
            ProjectRobotCatalogService generationCatalog,
            com.scholarmba.ai.robot.catalog.admin.service.StandardRobotCatalogProvisioning provisioning) {
        this.provisioning = provisioning;
        this.readService = readService;
        this.validationService = validationService;
        this.adminService = adminService;
        this.certificationService = certificationService;
        this.physicalProofService = physicalProofService;
        this.generationCatalog = generationCatalog;
    }

    @GetMapping({"", "/"})
    public ProjectRobotCatalogAdminResponse catalog(@PathVariable UUID projectId) {
        return readService.catalog(projectId);
    }

    @GetMapping("/validation")
    public CatalogValidationResponse validation(@PathVariable UUID projectId) {
        return validationService.validate(projectId);
    }

    /** Returns 200 for ELIGIBLE and 409 with the persisted eligibility status for a blocked catalog. */
    @GetMapping("/eligibility")
    public ResponseEntity<CatalogEligibilityResponse> eligibility(@PathVariable UUID projectId) {
        try {
            ProjectRobotCatalogSnapshot snapshot = generationCatalog.loadRequiredForGeneration(projectId);
            return ResponseEntity.ok(new CatalogEligibilityResponse(projectId, snapshot.configurationVersion(), true,
                    "ELIGIBLE", "Catalogue certifie eligible"));
        } catch (ProjectRobotCatalogUnavailableException unavailable) {
            String status = unavailable.catalogEligibilityStatus() == null
                    ? "CATALOG_CONFIGURATION_INVALID" : unavailable.catalogEligibilityStatus();
            String diagnostic = provisioning == null ? "" : provisioning.diagnostic(projectId)
                    .map(value -> " (" + value + ")").orElse("");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new CatalogEligibilityResponse(projectId,
                    unavailable.configurationVersion(), false, status, unavailable.getMessage() + diagnostic));
        }
    }

    @GetMapping("/approved-resources")
    public List<RobotResourceAdminResponse> approvedResources(@PathVariable UUID projectId) {
        return readService.approvedResources(projectId);
    }

    @GetMapping("/keywords/{keywordId}")
    public RobotKeywordAdminResponse keyword(@PathVariable UUID projectId, @PathVariable UUID keywordId) {
        return readService.keyword(projectId, keywordId);
    }

    @PutMapping("/resources/{resourceId}")
    public CatalogMutationResponse associateResource(@PathVariable UUID projectId, @PathVariable UUID resourceId,
                                                      @Valid @RequestBody RobotResourceAssociationRequest request) {
        return adminService.associateResource(projectId, resourceId, request);
    }

    @PatchMapping("/resources/{resourceId}/status")
    public CatalogMutationResponse resourceStatus(@PathVariable UUID projectId, @PathVariable UUID resourceId,
                                                  @Valid @RequestBody RobotCatalogStatusRequest request) {
        return adminService.resourceStatus(projectId, resourceId, request);
    }

    @PostMapping("/resources/{resourceId}/content-change")
    public CatalogMutationResponse resourceContentChanged(@PathVariable UUID projectId, @PathVariable UUID resourceId,
                                                          @Valid @RequestBody VersionedCatalogRequest request) {
        return adminService.resourceContentChanged(projectId, resourceId, request);
    }

    @DeleteMapping("/resources/{resourceId}")
    public CatalogMutationResponse dissociateResource(@PathVariable UUID projectId, @PathVariable UUID resourceId,
                                                       @Valid @RequestBody VersionedCatalogRequest request) {
        return adminService.dissociateResource(projectId, resourceId, request);
    }

    @PostMapping("/keywords")
    @ResponseStatus(HttpStatus.CREATED)
    public CatalogMutationResponse createKeyword(@PathVariable UUID projectId,
                                                 @Valid @RequestBody RobotKeywordRequest request) {
        return adminService.createKeyword(projectId, request);
    }

    @PutMapping("/keywords/{keywordId}")
    public CatalogMutationResponse updateKeyword(@PathVariable UUID projectId, @PathVariable UUID keywordId,
                                                 @Valid @RequestBody RobotKeywordRequest request) {
        return adminService.updateKeyword(projectId, keywordId, request);
    }

    @PatchMapping("/keywords/{keywordId}/status")
    public CatalogMutationResponse keywordStatus(@PathVariable UUID projectId, @PathVariable UUID keywordId,
                                                 @Valid @RequestBody RobotCatalogStatusRequest request) {
        return adminService.keywordStatus(projectId, keywordId, request);
    }

    @DeleteMapping("/keywords/{keywordId}")
    public CatalogMutationResponse deleteKeyword(@PathVariable UUID projectId, @PathVariable UUID keywordId,
                                                 @Valid @RequestBody VersionedCatalogRequest request) {
        return adminService.deleteKeyword(projectId, keywordId, request);
    }

    @PutMapping("/profile")
    public CatalogMutationResponse updateProfile(@PathVariable UUID projectId,
                                                 @Valid @RequestBody RobotProfileRequest request) {
        return adminService.updateProfile(projectId, request);
    }

    @PostMapping("/validate")
    public CatalogValidationMutationResponse validateAndRemember(@PathVariable UUID projectId,
                                                                 @Valid @RequestBody VersionedCatalogRequest request) {
        return adminService.validate(projectId, request);
    }

    @PostMapping("/activate")
    public CatalogMutationResponse activate(@PathVariable UUID projectId,
                                            @Valid @RequestBody VersionedCatalogRequest request) {
        return adminService.activate(projectId, request);
    }

    @PostMapping("/deactivate")
    public CatalogMutationResponse deactivate(@PathVariable UUID projectId,
                                              @Valid @RequestBody VersionedCatalogRequest request) {
        return adminService.deactivate(projectId, request);
    }

    @PostMapping("/certify")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void certify(@PathVariable UUID projectId, @Valid @RequestBody VersionedCatalogRequest request) {
        certificationService.certify(projectId, request.expectedConfigurationVersion());
    }

    @PostMapping("/physical-proof")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void applyPhysicalProof(@PathVariable UUID projectId, @Valid @RequestBody VersionedCatalogRequest request) {
        physicalProofService.apply(projectId, request.expectedConfigurationVersion());
    }
}
