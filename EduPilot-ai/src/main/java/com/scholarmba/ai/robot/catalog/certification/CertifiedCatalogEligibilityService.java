package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Read-only gate that reuses and re-verifies the persisted V4 certification. */
@Service
public class CertifiedCatalogEligibilityService {
    private static final Logger log = LoggerFactory.getLogger(CertifiedCatalogEligibilityService.class);
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private final CertificationRepository certifications;
    private final CertificationVerifier verifier;
    private final ObjectMapper json;

    public CertifiedCatalogEligibilityService(CertificationRepository certifications,
                                              CertificationVerifier verifier,
                                              ObjectMapper json) {
        this.certifications = certifications;
        this.verifier = verifier;
        this.json = json.copy().findAndRegisterModules();
    }

    public CatalogEligibilityResult evaluate(UUID requestedProjectId, ProjectRobotCatalogSnapshot snapshot,
                                             ProjectRobotCatalogAdminView view) {
        if (requestedProjectId == null || snapshot == null || view == null
                || !requestedProjectId.equals(snapshot.projectId())
                || !requestedProjectId.equals(view.projectId())
                || snapshot.configurationVersion() != view.configurationVersion()) {
            return rejected(CatalogEligibilityStatus.CATALOG_PROJECT_MISMATCH,
                    "Le contexte projet du catalogue certifié ne correspond pas");
        }
        if (!view.robotConfigured()) {
            return rejected(CatalogEligibilityStatus.CATALOG_PROJECT_ROBOT_NOT_CONFIGURED,
                    "Le projet n'autorise pas la génération Robot");
        }
        var profile = view.profile();
        if (profile == null || !requestedProjectId.equals(profile.projectId())) {
            return rejected(CatalogEligibilityStatus.CATALOG_PROJECT_MISMATCH,
                    "Le profil Robot n'appartient pas au projet demandé");
        }
        if (!profile.catalogConfigured() || !profile.resourcesConfigured()) {
            return rejected(CatalogEligibilityStatus.CATALOG_PROFILE_INACTIVE,
                    "Le profil Robot n'est pas actif");
        }
        if (profile.validatedConfigurationVersion() == null || profile.validatedAt() == null) {
            return rejected(CatalogEligibilityStatus.CATALOG_VALIDATION_MISSING,
                    "Le catalogue actif n'a pas de validation enregistrée");
        }
        if (profile.validatedConfigurationVersion() != view.configurationVersion()) {
            return rejected(CatalogEligibilityStatus.CATALOG_VALIDATION_OBSOLETE,
                    "La validation ne correspond pas à la version courante");
        }
        if (profile.activatedAt() == null || profile.activatedAt().isBefore(profile.validatedAt())) {
            return rejected(CatalogEligibilityStatus.CATALOG_ACTIVATION_MISSING,
                    "L'activation du catalogue courant est absente ou incohérente");
        }

        Map<String, Object> adminManifest = RobotCatalogManifestFactory.from(view);
        Map<String, Object> snapshotManifest = RobotCatalogManifestFactory.from(snapshot);
        String manifestHash = verifier.hash(adminManifest);
        if (!manifestHash.equals(verifier.hash(snapshotManifest))) {
            return rejected(CatalogEligibilityStatus.CATALOG_MANIFEST_MISMATCH,
                    "Le snapshot de génération diffère du manifeste actif");
        }

        long version = view.configurationVersion();
        var stored = certifications.findLatest(requestedProjectId, version).orElse(null);
        if (stored == null) {
            if (certifications.findLatest(requestedProjectId).isPresent()) {
                return rejected(CatalogEligibilityStatus.CATALOG_CERTIFICATION_VERSION_MISMATCH,
                        "La certification disponible concerne une autre version");
            }
            return rejected(CatalogEligibilityStatus.CATALOG_CERTIFICATION_MISSING,
                    "Aucune certification V4 n'est disponible");
        }
        if (stored.projectId() == null || !requestedProjectId.equals(stored.projectId())) {
            return rejected(CatalogEligibilityStatus.CATALOG_PROJECT_MISMATCH,
                    "La certification ne correspond pas au projet courant");
        }
        if (stored.configurationVersion() != version) {
            return rejected(CatalogEligibilityStatus.CATALOG_CERTIFICATION_VERSION_MISMATCH,
                    "La certification ne correspond pas à la version courante");
        }
        if (stored.expiresAt() == null || !stored.expiresAt().isAfter(Instant.now())) {
            return rejected(CatalogEligibilityStatus.CATALOG_CERTIFICATION_EXPIRED,
                    "La certification V4 est expirée");
        }
        if (!manifestHash.equals(stored.manifestHash())) {
            return rejected(CatalogEligibilityStatus.CATALOG_MANIFEST_MISMATCH,
                    "Le manifeste actif diffère du manifeste certifié");
        }

        RunnerCertification attestation;
        try {
            attestation = json.readValue(stored.report(), RunnerCertification.class);
        } catch (Exception exception) {
            log.warn("Persisted V4 attestation integrity check failed: project={}, configurationVersion={}, control=reportParsing",
                    stored.projectId(), stored.configurationVersion());
            return rejected(CatalogEligibilityStatus.CATALOG_ATTESTATION_INVALID,
                    "Le rapport de certification persisté est invalide");
        }
        if (!rowMatchesAttestation(stored, attestation)) {
            return rejected(CatalogEligibilityStatus.CATALOG_ATTESTATION_INVALID,
                    "L'attestation ne correspond pas à son enregistrement");
        }
        try {
            verifier.verify(attestation, requestedProjectId, version, stored.nonce(), adminManifest);
            if (stored.attestationHash() == null
                    || !stored.attestationHash().equals(verifier.hash(attestation))) {
                log.warn("Persisted V4 attestation integrity check failed: project={}, configurationVersion={}, field=attestationHash",
                        stored.projectId(), stored.configurationVersion());
                return rejected(CatalogEligibilityStatus.CATALOG_ATTESTATION_INVALID,
                        "L'empreinte de l'attestation est invalide");
            }
        } catch (CertificationVerifier.CertificationRejected exception) {
            log.warn("Persisted V4 attestation integrity check failed: project={}, configurationVersion={}, control={}",
                    stored.projectId(), stored.configurationVersion(), exception.control());
            return rejected(CatalogEligibilityStatus.CATALOG_ATTESTATION_INVALID,
                    "L'attestation V4 n'est pas valide");
        } catch (IllegalStateException exception) {
            log.warn("Persisted V4 attestation integrity check failed: project={}, configurationVersion={}, control=attestationHashCalculation",
                    stored.projectId(), stored.configurationVersion());
            return rejected(CatalogEligibilityStatus.CATALOG_ATTESTATION_INVALID,
                    "L'attestation V4 n'est pas valide");
        }

        return verifyPhysicalProofs(view, snapshot, attestation);
    }

    private CatalogEligibilityResult verifyPhysicalProofs(ProjectRobotCatalogAdminView view,
                                                           ProjectRobotCatalogSnapshot snapshot,
                                                           RunnerCertification attestation) {
        Map<String, RunnerCertification.Resource> attested = new HashMap<>();
        if (attestation.resources() == null) {
            return rejected(CatalogEligibilityStatus.CATALOG_PHYSICAL_PROOF_MISSING,
                    "Les preuves physiques sont absentes de l'attestation");
        }
        for (RunnerCertification.Resource resource : attestation.resources()) {
            if (resource == null || resource.relativePath() == null || resource.sha256() == null
                    || !SHA256.matcher(resource.sha256()).matches()
                    || attested.put(resource.relativePath(), resource) != null) {
                return rejected(CatalogEligibilityStatus.CATALOG_PHYSICAL_PROOF_MISMATCH,
                        "Les preuves physiques attestées sont incohérentes");
            }
        }
        Map<String, String> snapshotProofs = new HashMap<>();
        for (var resource : snapshot.resources()) {
            if (resource.relativePath() == null || resource.sha256() == null
                    || snapshotProofs.put(resource.relativePath(), resource.sha256()) != null) {
                return rejected(CatalogEligibilityStatus.CATALOG_PHYSICAL_PROOF_MISMATCH,
                        "Le snapshot de génération ne correspond pas aux preuves physiques");
            }
        }
        int activeCount = 0;
        for (AdminRobotResource resource : view.resources()) {
            if (!resource.registryActive() || !Boolean.TRUE.equals(resource.associationActive())) continue;
            activeCount++;
            if (resource.sha256() == null || !SHA256.matcher(resource.sha256()).matches()
                    || resource.physicalVerifiedAt() == null) {
                return rejected(CatalogEligibilityStatus.CATALOG_PHYSICAL_PROOF_MISSING,
                        "Une ressource active ne possède pas de preuve physique persistée");
            }
            RunnerCertification.Resource proof = attested.get(resource.relativePath());
            if (proof == null || !Objects.equals(proof.sha256(), resource.sha256())
                    || !Objects.equals(snapshotProofs.get(resource.relativePath()), resource.sha256())
                    || attestation.verifiedAt() == null
                    || resource.physicalVerifiedAt().isBefore(attestation.verifiedAt())) {
                return rejected(CatalogEligibilityStatus.CATALOG_PHYSICAL_PROOF_MISMATCH,
                        "Une ressource active diffère de la preuve certifiée");
            }
        }
        if (activeCount != attested.size() || activeCount != snapshotProofs.size()) {
            return rejected(CatalogEligibilityStatus.CATALOG_PHYSICAL_PROOF_MISMATCH,
                    "Le périmètre des ressources diffère de l'attestation");
        }
        return CatalogEligibilityResult.eligibleResult();
    }

    private boolean rowMatchesAttestation(CertificationRepository.StoredCertification stored,
                                          RunnerCertification attestation) {
        List<String> mismatchedFields = new ArrayList<>();
        if (attestation == null) {
            mismatchedFields.add("report");
        } else {
            if (!Objects.equals(stored.manifestHash(), attestation.manifestHash())) mismatchedFields.add("manifestHash");
            if (!Objects.equals(stored.nonce(), attestation.nonce())) mismatchedFields.add("nonce");
            if (!Objects.equals(stored.projectId(), attestation.projectId())) mismatchedFields.add("projectId");
            if (stored.configurationVersion() != attestation.configurationVersion())
                mismatchedFields.add("configurationVersion");
            // PostgreSQL TIMESTAMPTZ stores microseconds while the signed JSON report
            // retains Instant nanoseconds. Compare duplicate columns at DB precision;
            // full signature and attestation hash are still verified below.
            if (!samePostgresTimestamp(stored.verifiedAt(), attestation.verifiedAt()))
                mismatchedFields.add("verifiedAt");
            if (!samePostgresTimestamp(stored.expiresAt(), attestation.expiresAt()))
                mismatchedFields.add("expiresAt");
        }
        if (!mismatchedFields.isEmpty()) {
            // Field names only: never log nonce, hashes, signatures or the signed report.
            log.warn("Persisted V4 attestation row mismatch for project {} configuration version {}: fields {}",
                    stored.projectId(), stored.configurationVersion(), mismatchedFields);
            return false;
        }
        return true;
    }

    private boolean samePostgresTimestamp(Instant persisted, Instant attested) {
        return persisted != null && attested != null
                && persisted.equals(postgresTimestamp(attested));
    }

    /** PostgreSQL timestamp input rounds to the nearest microsecond (the driver uses the same rule). */
    private Instant postgresTimestamp(Instant value) {
        return value.plusNanos(500).truncatedTo(ChronoUnit.MICROS);
    }

    private CatalogEligibilityResult rejected(CatalogEligibilityStatus status, String message) {
        return CatalogEligibilityResult.rejected(status, message);
    }
}
