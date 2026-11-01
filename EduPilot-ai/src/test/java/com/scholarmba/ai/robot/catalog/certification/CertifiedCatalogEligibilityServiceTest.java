package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeyword;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeywordArgument;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotProfile;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeywordArgument;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotProfile;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotResource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CertifiedCatalogEligibilityServiceTest {
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID RESOURCE = UUID.fromString("00000000-0000-0000-0000-000000002001");
    private static final UUID KEYWORD = UUID.fromString("00000000-0000-0000-0000-000000003001");
    private static final UUID ARGUMENT = UUID.fromString("00000000-0000-0000-0000-000000004001");
    private static final long VERSION = 7L;
    private static final String SHA = "a".repeat(64);
    private static final Instant VERIFIED = Instant.parse("2026-10-21T10:00:00Z");
    private static final Instant EXPIRES = Instant.parse("2099-10-21T10:15:00Z");
    private static final Instant PHYSICAL_VERIFIED = VERIFIED.plusSeconds(1);

    private CertificationRepository certifications;
    private CertificationVerifier verifier;
    private ObjectMapper json;
    private CertifiedCatalogEligibilityService service;
    private ProjectRobotCatalogAdminView view;
    private ProjectRobotCatalogSnapshot snapshot;
    private RunnerCertification attestation;
    private CertificationRepository.StoredCertification stored;

    @BeforeEach
    void setUp() throws Exception {
        certifications = mock(CertificationRepository.class);
        verifier = mock(CertificationVerifier.class);
        json = new ObjectMapper().findAndRegisterModules();
        CertificationVerifier hasher = new CertificationVerifier(new CertificationProperties(), json);
        when(verifier.hash(any())).thenAnswer(call -> hasher.hash(call.getArgument(0)));
        service = new CertifiedCatalogEligibilityService(certifications, verifier, json);
        view = adminView(PROJECT, VERSION, SHA, PHYSICAL_VERIFIED, true);
        snapshot = snapshot(PROJECT, VERSION);
        String manifestHash = hasher.hash(RobotCatalogManifestFactory.from(view));
        attestation = new RunnerCertification(PROJECT, VERSION, manifestHash, "runner", "1",
                "sha256:" + "b".repeat(64), VERIFIED, EXPIRES, "nonce",
                List.of(new RunnerCertification.Resource("common.robot", SHA)),
                List.of(new RunnerCertification.Keyword("Aller a la page EduPilot", true, List.of("path"))),
                "key", "signature");
        stored = stored(PROJECT, VERSION, manifestHash, attestation);
        when(certifications.findLatest(PROJECT, VERSION)).thenReturn(Optional.of(stored));
        when(certifications.findLatest(PROJECT)).thenReturn(Optional.of(stored));
    }

    @Test
    void acceptsOnlyTheActiveCurrentCatalogWithReverifiedV4AttestationAndPhysicalProofs() {
        CatalogEligibilityResult result = service.evaluate(PROJECT, snapshot, view);

        assertThat(result.status()).isEqualTo(CatalogEligibilityStatus.ELIGIBLE);
        verify(verifier).verify(attestation, PROJECT, VERSION, "nonce", RobotCatalogManifestFactory.from(view));
        verify(certifications, never()).insert(any(), any(), org.mockito.ArgumentMatchers.anyLong(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void projectVersionAdvanceMakesRetainedValidationObsoleteBeforeCheckingUnexpiredCertification() {
        var advanced = new ProjectRobotCatalogAdminView(PROJECT, VERSION + 1, view.robotConfigured(),
                view.profile(), view.resources(), view.keywords());
        assertThat(stored.expiresAt()).isAfter(Instant.now());
        var result = service.evaluate(PROJECT, snapshot(PROJECT, VERSION + 1), advanced);
        assertStatus(result, CatalogEligibilityStatus.CATALOG_VALIDATION_OBSOLETE);
        assertThat(result.message()).isEqualTo("La validation ne correspond pas à la version courante");
        org.mockito.Mockito.verifyNoInteractions(certifications);
        verify(verifier, never()).verify(any(), any(), org.mockito.ArgumentMatchers.anyLong(), any(), any());
    }

    @Test
    void rejectsAnActiveCatalogWithoutCertification() {
        when(certifications.findLatest(PROJECT, VERSION)).thenReturn(Optional.empty());
        when(certifications.findLatest(PROJECT)).thenReturn(Optional.empty());

        assertStatus(service.evaluate(PROJECT, snapshot, view),
                CatalogEligibilityStatus.CATALOG_CERTIFICATION_MISSING);
        verify(verifier, never()).verify(any(), any(), org.mockito.ArgumentMatchers.anyLong(), any(), any());
    }

    @Test
    void rejectsExpiredCertificationWithoutChangingItsLifetime() throws Exception {
        RunnerCertification expired = new RunnerCertification(PROJECT, VERSION, attestation.manifestHash(),
                attestation.runnerId(), attestation.verifierVersion(), attestation.imageDigest(),
                Instant.parse("2000-01-01T10:00:00Z"), Instant.parse("2000-01-01T10:15:00Z"), attestation.nonce(),
                attestation.resources(), attestation.keywords(), attestation.keyId(), attestation.signature());
        when(certifications.findLatest(PROJECT, VERSION)).thenReturn(Optional.of(
                stored(PROJECT, VERSION, attestation.manifestHash(), expired)));

        assertStatus(service.evaluate(PROJECT, snapshot, view),
                CatalogEligibilityStatus.CATALOG_CERTIFICATION_EXPIRED);
    }

    @Test
    void distinguishesAStaleConfigurationCertificationFromAnAbsentOne() {
        when(certifications.findLatest(PROJECT, VERSION)).thenReturn(Optional.empty());
        when(certifications.findLatest(PROJECT)).thenReturn(Optional.of(new CertificationRepository.StoredCertification(
                PROJECT, VERSION - 1, stored.manifestHash(), stored.nonce(), stored.report(), stored.verifiedAt(),
                stored.expiresAt(), stored.attestationHash())));

        assertStatus(service.evaluate(PROJECT, snapshot, view),
                CatalogEligibilityStatus.CATALOG_CERTIFICATION_VERSION_MISMATCH);
    }

    @Test
    void rejectsManifestDifferentFromTheCertifiedManifest() {
        CertificationRepository.StoredCertification changed = new CertificationRepository.StoredCertification(
                PROJECT, VERSION, "c".repeat(64), stored.nonce(), stored.report(), stored.verifiedAt(),
                stored.expiresAt(), stored.attestationHash());
        when(certifications.findLatest(PROJECT, VERSION)).thenReturn(Optional.of(changed));

        assertStatus(service.evaluate(PROJECT, snapshot, view), CatalogEligibilityStatus.CATALOG_MANIFEST_MISMATCH);
    }

    @Test
    void rejectsAResourceWhosePhysicalShaChangedAfterCertification() throws Exception {
        view = adminView(PROJECT, VERSION, "d".repeat(64), PHYSICAL_VERIFIED, true);
        CertificationVerifier hasher = new CertificationVerifier(new CertificationProperties(), json);
        String manifestHash = hasher.hash(RobotCatalogManifestFactory.from(view));
        RunnerCertification proofForOldContent = new RunnerCertification(PROJECT, VERSION, manifestHash,
                attestation.runnerId(), attestation.verifierVersion(), attestation.imageDigest(), VERIFIED, EXPIRES,
                attestation.nonce(), attestation.resources(), attestation.keywords(), attestation.keyId(),
                attestation.signature());
        when(certifications.findLatest(PROJECT, VERSION)).thenReturn(Optional.of(
                stored(PROJECT, VERSION, manifestHash, proofForOldContent)));

        assertStatus(service.evaluate(PROJECT, snapshot, view),
                CatalogEligibilityStatus.CATALOG_PHYSICAL_PROOF_MISMATCH);
    }

    @Test
    void rejectsGenerationSnapshotWhosePersistedShaDiffersFromTheCertifiedView() {
        snapshot = snapshot(PROJECT, VERSION, "e".repeat(64));

        assertStatus(service.evaluate(PROJECT, snapshot, view),
                CatalogEligibilityStatus.CATALOG_PHYSICAL_PROOF_MISMATCH);
    }

    @Test
    void rejectsMissingPersistedPhysicalProof() {
        view = adminView(PROJECT, VERSION, null, null, true);

        assertStatus(service.evaluate(PROJECT, snapshot, view),
                CatalogEligibilityStatus.CATALOG_PHYSICAL_PROOF_MISSING);
    }

    @Test
    void rejectsCertificationPersistedForAnotherProject() throws Exception {
        when(certifications.findLatest(PROJECT, VERSION)).thenReturn(Optional.of(
                stored(OTHER_PROJECT, VERSION, stored.manifestHash(), attestation)));

        assertStatus(service.evaluate(PROJECT, snapshot, view), CatalogEligibilityStatus.CATALOG_PROJECT_MISMATCH);
    }

    @Test
    void rejectsInvalidV4AttestationInsteadOfReportingMissingCapability() {
        doThrow(new CertificationVerifier.CertificationRejected()).when(verifier)
                .verify(any(), any(), org.mockito.ArgumentMatchers.anyLong(), any(), any());

        assertStatus(service.evaluate(PROJECT, snapshot, view),
                CatalogEligibilityStatus.CATALOG_ATTESTATION_INVALID);
    }

    @Test
    void acceptsPersistedPostgresMicrosecondsWhileVerifyingTheFullSignedNanosecondReport() throws Exception {
        Instant preciseVerifiedAt = VERIFIED.plusNanos(123_456_789);
        Instant preciseExpiresAt = EXPIRES.plusNanos(987_654_321);
        attestation = new RunnerCertification(PROJECT, VERSION, stored.manifestHash(), "runner", "1",
                "sha256:" + "b".repeat(64), preciseVerifiedAt, preciseExpiresAt, "nonce",
                List.of(new RunnerCertification.Resource("common.robot", SHA)),
                List.of(new RunnerCertification.Keyword("Aller a la page EduPilot", true, List.of("path"))),
                "key", "signature");
        stored = new CertificationRepository.StoredCertification(PROJECT, VERSION, stored.manifestHash(), "nonce",
                json.writeValueAsString(attestation), postgresTimestamp(preciseVerifiedAt), postgresTimestamp(preciseExpiresAt),
                verifierHash(attestation));
        when(certifications.findLatest(PROJECT, VERSION)).thenReturn(Optional.of(stored));

        CatalogEligibilityResult result = service.evaluate(PROJECT, snapshot, view);

        assertThat(stored.verifiedAt()).isNotEqualTo(attestation.verifiedAt());
        assertThat(stored.expiresAt()).isNotEqualTo(attestation.expiresAt());
        assertThat(result.status()).isEqualTo(CatalogEligibilityStatus.ELIGIBLE);
        verify(verifier).verify(attestation, PROJECT, VERSION, "nonce", RobotCatalogManifestFactory.from(view));
    }

    @Test
    void rejectsPersistedTimestampChangedByAFullDatabaseMicrosecond() throws Exception {
        Instant preciseVerifiedAt = VERIFIED.plusNanos(123_456_789);
        RunnerCertification precise = new RunnerCertification(PROJECT, VERSION, stored.manifestHash(), "runner", "1",
                "sha256:" + "b".repeat(64), preciseVerifiedAt, EXPIRES, "nonce",
                attestation.resources(), attestation.keywords(), "key", "signature");
        CertificationRepository.StoredCertification altered = new CertificationRepository.StoredCertification(PROJECT,
                VERSION, stored.manifestHash(), "nonce", json.writeValueAsString(precise),
                postgresTimestamp(preciseVerifiedAt).plus(1, ChronoUnit.MICROS), EXPIRES,
                verifierHash(precise));
        when(certifications.findLatest(PROJECT, VERSION)).thenReturn(Optional.of(altered));

        assertStatus(service.evaluate(PROJECT, snapshot, view), CatalogEligibilityStatus.CATALOG_ATTESTATION_INVALID);
    }

    @Test
    void rejectsSnapshotFromAnotherProjectBeforeReadingCertification() {
        assertStatus(service.evaluate(PROJECT, snapshot(OTHER_PROJECT, VERSION), view),
                CatalogEligibilityStatus.CATALOG_PROJECT_MISMATCH);
        verify(certifications, never()).findLatest(any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void rejectsProjectNotEnabledForRobotGeneration() {
        assertStatus(service.evaluate(PROJECT, snapshot,
                adminView(PROJECT, VERSION, SHA, PHYSICAL_VERIFIED, false)),
                CatalogEligibilityStatus.CATALOG_PROJECT_ROBOT_NOT_CONFIGURED);
    }

    @Test
    void canonicalManifestIsIdenticalForAdminViewAndGenerationSnapshot() {
        CertificationVerifier hasher = new CertificationVerifier(new CertificationProperties(), json);

        assertThat(hasher.hash(RobotCatalogManifestFactory.from(view)))
                .isEqualTo(hasher.hash(RobotCatalogManifestFactory.from(snapshot)));
    }

    private CertificationRepository.StoredCertification stored(UUID projectId, long version, String manifestHash,
                                                                 RunnerCertification value) throws Exception {
        return new CertificationRepository.StoredCertification(projectId, version, manifestHash, value.nonce(),
                json.writeValueAsString(value), value.verifiedAt(), value.expiresAt(), verifierHash(value));
    }

    private String verifierHash(RunnerCertification value) {
        return new CertificationVerifier(new CertificationProperties(), json).hash(value);
    }

    private Instant postgresTimestamp(Instant value) {
        return value.plusNanos(500).truncatedTo(ChronoUnit.MICROS);
    }

    private static ProjectRobotCatalogAdminView adminView(UUID projectId, long version, String sha,
                                                           Instant physicalVerifiedAt, boolean robotConfigured) {
        AdminRobotProfile profile = new AdminRobotProfile(projectId, "1.0", "Ouvrir le navigateur",
                "Fermer le navigateur", true, true, version, VERIFIED.minusSeconds(30),
                VERIFIED.minusSeconds(10));
        AdminRobotResource resource = new AdminRobotResource(RESOURCE, "common", "Common", "common.robot", sha,
                physicalVerifiedAt, true, true, true, 0);
        AdminRobotKeywordArgument argument = new AdminRobotKeywordArgument(ARGUMENT, 0, "path", "ROUTE", 32,
                true, List.of("/eleves"));
        AdminRobotKeyword keyword = new AdminRobotKeyword(KEYWORD, projectId, RESOURCE,
                "Aller a la page EduPilot", "alleralapageedupilot", null, true, 0, List.of(argument));
        return new ProjectRobotCatalogAdminView(projectId, version, robotConfigured, profile,
                List.of(resource), List.of(keyword));
    }

    private static ProjectRobotCatalogSnapshot snapshot(UUID projectId, long version) {
        return snapshot(projectId, version, SHA);
    }

    private static ProjectRobotCatalogSnapshot snapshot(UUID projectId, long version, String sha) {
        ProjectRobotProfile profile = new ProjectRobotProfile(projectId, "1.0", "Ouvrir le navigateur",
                "Fermer le navigateur", true, true);
        ProjectRobotResource resource = new ProjectRobotResource(RESOURCE, "common", "Common", "common.robot",
                sha, 0);
        ProjectRobotKeywordArgument argument = new ProjectRobotKeywordArgument(ARGUMENT, 0, "path", "ROUTE", 32,
                true, List.of("/eleves"));
        ProjectRobotKeyword keyword = new ProjectRobotKeyword(KEYWORD, RESOURCE, "Aller a la page EduPilot",
                "alleralapageedupilot", null, 0, List.of(argument));
        return new ProjectRobotCatalogSnapshot(projectId, version, profile, List.of(resource), List.of(keyword));
    }

    private static void assertStatus(CatalogEligibilityResult result, CatalogEligibilityStatus expected) {
        assertThat(result.eligible()).isFalse();
        assertThat(result.status()).isEqualTo(expected);
        assertThat(result.message()).isNotBlank();
    }
}
