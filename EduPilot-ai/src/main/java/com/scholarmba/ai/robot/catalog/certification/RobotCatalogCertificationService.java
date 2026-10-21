package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeyword;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminWriteRepository;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminReadService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

@Service
public class RobotCatalogCertificationService {
    private static final Logger LOGGER = LoggerFactory.getLogger(RobotCatalogCertificationService.class);

    private final ProjectRobotCatalogAdminReadService read;
    private final RunnerCertificationClient client;
    private final CertificationVerifier verifier;
    private final CertificationRepository repo;
    private final RobotCatalogAdminWriteRepository locks;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public RobotCatalogCertificationService(ProjectRobotCatalogAdminReadService read, RunnerCertificationClient client,
                                            CertificationVerifier verifier, CertificationRepository repo,
                                            RobotCatalogAdminWriteRepository locks, ObjectMapper json,
                                            TransactionTemplate transaction) {
        this.read = read;
        this.client = client;
        this.verifier = verifier;
        this.repo = repo;
        this.locks = locks;
        this.json = json.copy().findAndRegisterModules()
                .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
        this.transaction = transaction;
    }

    public void certify(UUID project, long expected) {
        ProjectRobotCatalogAdminView view = read.load(project);
        if (view.configurationVersion() != expected) throw new CertificationException("CONFIGURATION_VERSION_CONFLICT");
        Map<String, Object> manifest = manifest(view);
        String nonce = nonce();
        RunnerCertification attestation = client.certify(project, expected, nonce, manifest);
        try {
            verifier.verify(attestation, project, expected, nonce, manifest);
        } catch (CertificationVerifier.CertificationRejected exception) {
            throw new CertificationException("ATTESTATION_INVALID", exception);
        }
        if (attestation.resources() == null || attestation.keywords() == null
                || attestation.keywords().stream().anyMatch(keyword -> !keyword.found())) {
            throw new CertificationException("RUNNER_REPORT_INVALID");
        }
        persist(project, expected, manifest, attestation);
    }

    public void persist(UUID project, long expected, Object manifest, RunnerCertification attestation) {
        transaction.executeWithoutResult(status -> {
            long actual = locks.lockProjectVersion(project)
                    .orElseThrow(() -> new CertificationException("PROJECT_NOT_FOUND"));
            ProjectRobotCatalogAdminView current = read.load(project);
            if (actual != expected || current.configurationVersion() != expected
                    || !verifier.hash(manifest(current)).equals(attestation.manifestHash())) {
                throw new CertificationException("CONFIGURATION_VERSION_CONFLICT");
            }

            final String payload;
            try {
                payload = json.writeValueAsString(attestation);
            } catch (Exception exception) {
                throw persistenceFailure("json-serialization", exception);
            }

            try {
                repo.insert(UUID.randomUUID(), project, expected, attestation.manifestHash(), attestation.runnerId(),
                        attestation.verifierVersion(), attestation.imageDigest(), attestation.keyId(),
                        attestation.verifiedAt(), attestation.expiresAt(), attestation.nonce(), verifier.hash(attestation),
                        attestation.signature(), payload);
            } catch (DataIntegrityViolationException exception) {
                throw new CertificationException("CERTIFICATION_REPLAY", exception);
            } catch (CertificationException exception) {
                throw exception;
            } catch (Exception exception) {
                throw persistenceFailure("jdbc-insert", exception);
            }
        });
    }

    static Map<String, Object> manifest(ProjectRobotCatalogAdminView view) {
        return Map.of(
                "resources", view.resources().stream()
                        .filter(resource -> resource.registryActive() && Boolean.TRUE.equals(resource.associationActive()))
                        .map(resource -> Map.of("relativePath", resource.relativePath())).toList(),
                "keywords", view.keywords().stream().filter(AdminRobotKeyword::active)
                        .map(keyword -> Map.of("name", keyword.name(), "arguments", keyword.arguments().stream()
                                .map(argument -> Map.of("name", argument.name())).toList())).toList());
    }

    private CertificationException persistenceFailure(String step, Exception exception) {
        Throwable root = exception;
        SQLException sqlException = null;
        for (Throwable current = exception; current != null; current = current.getCause()) {
            root = current;
            if (current instanceof SQLException sql) sqlException = sql;
        }
        LOGGER.warn("Robot certification persistence failed: step={}, exceptionType={}, rootCauseType={}, sqlState={}, sqlErrorCode={}",
                step, exception.getClass().getName(), root.getClass().getName(),
                sqlException == null ? null : sqlException.getSQLState(),
                sqlException == null ? null : sqlException.getErrorCode());
        return new CertificationException("CERTIFICATION_PERSISTENCE_FAILED", exception);
    }

    private String nonce() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}
