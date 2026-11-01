package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminWriteRepository;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminReadService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** Promotes no client-supplied value: only a current V4 server-verified attestation can update V3 proof columns. */
@Service
public class RobotCatalogPhysicalProofService {
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private final ProjectRobotCatalogAdminReadService read;
    private final CertificationRepository certifications;
    private final CertificationVerifier verifier;
    private final RobotCatalogAdminWriteRepository writes;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;

    public RobotCatalogPhysicalProofService(ProjectRobotCatalogAdminReadService read, CertificationRepository certifications,
                                            CertificationVerifier verifier, RobotCatalogAdminWriteRepository writes,
                                            TransactionTemplate transaction, ObjectMapper json) {
        this.read = read; this.certifications = certifications; this.verifier = verifier; this.writes = writes;
        this.transaction = transaction; this.json = json.copy().findAndRegisterModules();
    }

    public void apply(UUID projectId, long expectedConfigurationVersion) {
        transaction.executeWithoutResult(status -> {
            long actual = writes.lockProjectVersion(projectId).orElseThrow(() -> new CertificationException("PROJECT_NOT_FOUND"));
            if (actual != expectedConfigurationVersion) throw new CertificationException("CONFIGURATION_VERSION_CONFLICT");
            ProjectRobotCatalogAdminView current = read.load(projectId);
            Map<String, Object> manifest = RobotCatalogManifestFactory.from(current);
            CertificationRepository.StoredCertification stored = certifications.findCurrent(projectId, actual)
                    .orElseThrow(() -> new CertificationException("CURRENT_CERTIFICATION_NOT_FOUND"));
            if (!stored.expiresAt().isAfter(Instant.now()) || !verifier.hash(manifest).equals(stored.manifestHash()))
                throw new CertificationException("CERTIFICATION_OBSOLETE");
            RunnerCertification attestation;
            try { attestation = json.readValue(stored.report(), RunnerCertification.class); }
            catch (Exception exception) { throw new CertificationException("ATTESTATION_INVALID", exception); }
            try { verifier.verify(attestation, projectId, actual, stored.nonce(), manifest); }
            catch (CertificationVerifier.CertificationRejected exception) { throw new CertificationException("ATTESTATION_INVALID", exception); }
            Map<String, AdminRobotResource> resources = new HashMap<>();
            current.resources().stream().filter(resource -> resource.registryActive() && Boolean.TRUE.equals(resource.associationActive()))
                    .forEach(resource -> resources.put(resource.relativePath(), resource));
            if (attestation.resources() == null || attestation.resources().size() != resources.size())
                throw new CertificationException("PHYSICAL_PROOF_INVALID");
            for (RunnerCertification.Resource verified : attestation.resources()) {
                AdminRobotResource resource = resources.remove(verified.relativePath());
                if (resource == null || verified.sha256() == null || !SHA256.matcher(verified.sha256()).matches())
                    throw new CertificationException("PHYSICAL_PROOF_INVALID");
                if (resource.sha256() != null && !resource.sha256().equals(verified.sha256())
                        && !writes.lockOtherActiveProjectsUsingResource(projectId, resource.id()).isEmpty())
                    throw new CertificationException("RESOURCE_SHARED_BY_ACTIVE_CATALOG");
                if (!writes.recordPhysicalProof(resource.id(), verified.sha256()))
                    throw new CertificationException("PHYSICAL_PROOF_INVALID");
            }
            if (!resources.isEmpty()) throw new CertificationException("PHYSICAL_PROOF_INVALID");
        });
    }
}
