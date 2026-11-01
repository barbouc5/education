package com.scholarmba.ai.robot.scenario.publication;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.model.GeneratedRobotScenario;
import com.scholarmba.ai.robot.preview.*;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.service.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;
import static com.scholarmba.ai.robot.scenario.publication.PublicationContracts.*;

/** Durable orchestration through the storage port; never runs artifact I/O in a DB transaction. */
@Service
public class ScenarioPublicationService {
    private final DeterministicScenarioVerifier verifier;
    private final ScenarioPreparationRepository preparation;
    private final ScenarioPublicationRepository operations;
    private final RobotScenarioPersistenceRepository scenarios;
    private final RobotFileGenerator generator;
    private final RobotSuiteStorage storage;
    private final PreviewCodec codec;
    private final TransactionTemplate transaction;

    public ScenarioPublicationService(DeterministicScenarioVerifier verifier, ScenarioPreparationRepository preparation,
            ScenarioPublicationRepository operations, RobotScenarioPersistenceRepository scenarios, RobotFileGenerator generator,
            RobotSuiteStorage storage, PreviewCodec codec, PlatformTransactionManager manager) {
        this.verifier = verifier; this.preparation = preparation; this.operations = operations; this.scenarios = scenarios;
        this.generator = generator; this.storage = storage; this.codec = codec;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public StoredRobotScenarioVersion publish(UUID project, UUID scenario, UUID version) {
        // Also fail safely for direct Java callers that bypass Spring's NOT_SUPPORTED advice.
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Publication must run outside a transaction");
        var ticket = transaction.execute(s -> reserve(project, scenario, version, false));
        var operation = ticket.operation();
        var r = operation.reservation();
        if (operation.state() == State.PUBLISHED) {
            requireArtifact(r, ticket.source());
            return ticket.version();
        }
        try {
            var artifact = storage.publishStable(new GeneratedRobotScenario(r.fileName(), ticket.source()));
            requireReceipt(r, artifact);
        } catch (com.scholarmba.ai.robot.exception.RobotSuiteContentConflictException e) {
            throw new PreviewException(409, "PUBLICATION_ARTIFACT_CONFLICT");
        } catch (com.scholarmba.ai.robot.exception.RobotSuitePublicationException e) {
            // RESERVED remains durable and explicitly resumable, including a crash after the atomic move.
            throw new PreviewException(503, "PUBLICATION_RECOVERABLE");
        }
        requireArtifact(r, ticket.source());
        transaction.executeWithoutResult(s -> {
            var current = reserve(project, scenario, version, true);
            requireSame(r, current.operation().reservation());
            if (current.operation().state() == State.RESERVED) operations.artifactReady(r.id());
        });
        requireArtifact(r, ticket.source());
        return transaction.execute(s -> {
            var current = reserve(project, scenario, version, true);
            requireSame(r, current.operation().reservation());
            if (current.operation().state() == State.PUBLISHED) return current.version();
            verifier.recheckCatalog(project);
            var at = Instant.now().truncatedTo(ChronoUnit.MICROS);
            operations.complete(r.id(), at);
            return scenarios.markPublished(project, version, r.fileName(), at)
                    .orElseThrow(() -> new PreviewException(409, "PUBLICATION_STATE_CONFLICT"));
        });
    }

    @Transactional(readOnly = true)
    public Operation inspect(UUID project, UUID scenario, UUID version) {
        verifier.authorize(project, PROJECT_ACCESS);
        var op = operations.find(project, version).orElseThrow(() -> new PreviewException(404, "PUBLICATION_OPERATION_NOT_FOUND"));
        if (!op.reservation().scenarioId().equals(scenario)) throw new PreviewException(404, "SCENARIO_VERSION_NOT_FOUND");
        return op;
    }

    private Ticket reserve(UUID project, UUID scenario, UUID version, boolean continuation) {
        var actor = verifier.authorize(project, PUBLISH_SCENARIO);
        String requestHash = codec.hash(new Command(1, project, scenario, version, actor));
        verifier.lock(project, scenario, version);
        if (!continuation) scenarios.requireActiveScenario(project, scenario);
        // Completed results remain replayable after V4 expiry; no new publication takes place.
        var existing = operations.find(project, version);
        if (existing.isPresent()) {
            var op = existing.orElseThrow();
            if (!op.reservation().scenarioId().equals(scenario) || !op.reservation().requestHash().equals(requestHash))
                throw new PreviewException(409, "PUBLICATION_IDEMPOTENCY_CONFLICT");
            if (op.state() == State.PUBLISHED) {
                var stored = scenarios.findVersionById(project, version).orElseThrow(() -> new PreviewException(404, "SCENARIO_VERSION_NOT_FOUND"));
                if (stored.publicationStatus() != RobotScenarioVersionPublicationStatus.PUBLISHED
                        || !op.reservation().fileName().equals(stored.publishedSuiteReference()) || !op.publishedAt().equals(stored.publishedAt())
                        || !op.reservation().sourceSha256().equals(stored.robotSourceSha256())
                        || !op.reservation().sourceSha256().equals(ScenarioSourcePreparationService.sha256(stored.robotSource().getBytes(StandardCharsets.UTF_8))))
                    throw new PreviewException(409, "PUBLICATION_OPERATION_INTEGRITY_INVALID");
                return new Ticket(op, stored.robotSource(), stored);
            }
        }
        if (continuation && existing.isEmpty()) throw new PreviewException(409, "PUBLICATION_OPERATION_NOT_FOUND");
        var draft = continuation ? verifier.verifyAdmittedPublication(project, scenario, version)
                : verifier.verify(project, scenario, version);
        var row = preparation.preparation(project, version).orElseThrow(() -> new PreviewException(409, "SOURCE_PREPARATION_REQUIRED"));
        var p = row.preparation();
        if (!codec.hash(p).equals(row.integrityHash())) throw new PreviewException(409, "SOURCE_PREPARATION_INTEGRITY_INVALID");
        var approval = preparation.validation(project, version, p.validationId()).orElseThrow(() -> new PreviewException(409, "BUSINESS_VALIDATION_REQUIRED"));
        ScenarioBusinessValidationService.verifyIntegrity(approval, codec);
        if (!approval.validation().scenarioId().equals(scenario) || !approval.validation().contentHash().equals(draft.contentHash())
                || !p.contentHash().equals(draft.contentHash())) throw new PreviewException(409, "BUSINESS_VALIDATION_STALE");
        var source = generator.generate(draft.assembly().plan(), draft.catalog()).robotSource();
        byte[] bytes = source.getBytes(StandardCharsets.UTF_8);
        String hash = ScenarioSourcePreparationService.sha256(bytes);
        if (!p.projectId().equals(project) || !p.scenarioId().equals(scenario) || !p.versionId().equals(version)
                || !p.requestHash().equals(codec.hash(new PreparationCommand(project, scenario, version, p.validationId(), p.actor(), p.contentHash())))
                || !ScenarioSourcePreparationService.GENERATOR_VERSION.equals(p.generatorVersion())
                || !p.certificationHash().matches("[0-9a-f]{64}") || !hash.equals(p.sourceSha256()) || bytes.length != p.sourceBytes()
                || !source.equals(draft.version().robotSource()) || !hash.equals(draft.version().robotSourceSha256()))
            throw new PreviewException(409, "SCENARIO_SOURCE_INTEGRITY_INVALID");
        // Re-read only after the common lock protocol: another instance may have reserved in the meantime.
        var locked = operations.find(project, version);
        if (locked.isPresent()) {
            var op = locked.orElseThrow(); var r = op.reservation();
            if (!r.requestHash().equals(requestHash) || !r.contentHash().equals(draft.contentHash())
                    || !r.preparationHash().equals(row.integrityHash()) || !r.sourceSha256().equals(hash) || r.sourceBytes() != bytes.length)
                throw new PreviewException(409, "PUBLICATION_IDEMPOTENCY_CONFLICT");
            return new Ticket(op, source, draft.version());
        }
        verifier.recheckCatalog(project);
        var r = new Reservation(UUID.randomUUID(), project, scenario, version, actor, requestHash, draft.contentHash(), row.integrityHash(),
                hash, bytes.length, "scenario-" + version.toString().replace("-", "") + ".robot", Instant.now().truncatedTo(ChronoUnit.MICROS));
        return new Ticket(operations.insert(r), source, draft.version());
    }
    private void requireArtifact(Reservation r, String source) {
        if (!storage.matchesPublishedContent(r.fileName(), source)) throw new PreviewException(409, "PUBLICATION_ARTIFACT_CONFLICT");
    }
    private void requireReceipt(Reservation r, com.scholarmba.ai.robot.model.PublishedRobotSuite artifact) {
        if (artifact == null || !r.fileName().equals(artifact.artifactReference())
                || !r.sourceSha256().equals(artifact.sha256()) || r.sourceBytes() != artifact.byteSize())
            throw new PreviewException(409, "PUBLICATION_ARTIFACT_CONFLICT");
    }
    private void requireSame(Reservation a, Reservation b) {
        if (!a.equals(b)) throw new PreviewException(409, "PUBLICATION_IDEMPOTENCY_CONFLICT");
    }
    private record Ticket(Operation operation, String source, StoredRobotScenarioVersion version) { }
    private record Command(int schemaVersion, UUID projectId, UUID scenarioId, UUID versionId, ActorIdentity actor) { }
    private record PreparationCommand(UUID projectId, UUID scenarioId, UUID versionId, UUID validationId, ActorIdentity actor, String contentHash) { }
}
