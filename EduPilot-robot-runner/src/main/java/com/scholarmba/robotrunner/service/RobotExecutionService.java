package com.scholarmba.robotrunner.service;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.docker.DockerExecutionResult;
import com.scholarmba.robotrunner.docker.RobotExecutor;
import com.scholarmba.robotrunner.model.ExecutionResponse;
import com.scholarmba.robotrunner.model.ExecutionStatus;
import com.scholarmba.robotrunner.model.ReportType;
import com.scholarmba.robotrunner.model.VerifiedExecutionRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class RobotExecutionService {

    private static final Logger log = LoggerFactory.getLogger(RobotExecutionService.class);
    private static final Pattern SAFE_SUITE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,121}\\.robot");

    private final RobotExecutor robotExecutor;
    private final RobotRunnerProperties properties;
    private final Executor executionExecutor;
    private final VerifiedRequestAuthorizer verifiedAuthorizer;
    private final VerifiedBundleSnapshotter verifiedSnapshotter;
    private final ReportIntegrityService reportIntegrity;
    private final DockerExecutionImageVerifier imageVerifier;
    private final Semaphore verifiedSlots;
    private final ConcurrentHashMap<UUID, MutableExecution> executions = new ConcurrentHashMap<>();

    @Autowired
    public RobotExecutionService(
            RobotExecutor robotExecutor,
            RobotRunnerProperties properties,
            @Qualifier("robotExecutionExecutor") Executor executionExecutor,
            VerifiedRequestAuthorizer verifiedAuthorizer,
            VerifiedBundleSnapshotter verifiedSnapshotter,
            ReportIntegrityService reportIntegrity,
            DockerExecutionImageVerifier imageVerifier
    ) {
        this.robotExecutor = robotExecutor;
        this.properties = properties;
        this.executionExecutor = executionExecutor;
        this.verifiedAuthorizer = verifiedAuthorizer;
        this.verifiedSnapshotter = verifiedSnapshotter;
        this.reportIntegrity = reportIntegrity;
        this.imageVerifier = imageVerifier;
        // Includes capture, queue and execution: no unbounded concurrent in-memory snapshots.
        this.verifiedSlots = new Semaphore(properties.getMaxConcurrentExecutions() * 5);
    }

    RobotExecutionService(RobotExecutor robotExecutor, RobotRunnerProperties properties, Executor executionExecutor) {
        this(robotExecutor, properties, executionExecutor, new VerifiedRequestAuthorizer(properties),
                new VerifiedBundleSnapshotter(properties, new ObjectMapper().findAndRegisterModules()),
                new ReportIntegrityService(properties, new ObjectMapper().findAndRegisterModules()),
                new DockerExecutionImageVerifier(new ObjectMapper().findAndRegisterModules()));
    }

    public ExecutionResponse start(String suite, String baseUrl) {
        Path suitePath = validateSuite(suite);
        String validatedBaseUrl = validateBaseUrl(baseUrl);
        UUID id = UUID.randomUUID();
        MutableExecution execution = new MutableExecution(id, suitePath.getFileName().toString(), validatedBaseUrl);
        executions.put(id, execution);
        ExecutionResponse queuedResponse = execution.snapshot();
        try {
            executionExecutor.execute(() -> run(execution));
        } catch (RejectedExecutionException exception) {
            executions.remove(id);
            throw new ExecutionCapacityException();
        }
        return queuedResponse;
    }

    public ExecutionResponse startVerified(VerifiedExecutionRequest request) {
        if (!verifiedSlots.tryAcquire()) throw new ExecutionCapacityException();
        boolean submitted = false;
        try {
            String validatedBaseUrl = validateBaseUrl(request.baseUrl());
            verifiedAuthorizer.authorizeAndConsume(request);
            try {
                requireCertifiedExecutionImage(request.imageDigest());
            } catch (VerifiedBundleException exception) {
                log.warn("verified_execution_rejected stage={} reason={} causeType={} authorizationId={}",
                        exception.stage(), exception.reasonCode(), causeType(exception), request.authorizationId());
                throw exception;
            }
            byte[] bundle;
            try {
                bundle = verifiedSnapshotter.capture(request);
            } catch (VerifiedBundleException exception) {
                log.warn("verified_execution_rejected stage={} reason={} causeType={} authorizationId={} suiteReference={} resourcePaths={}",
                        exception.stage(), exception.reasonCode(), causeType(exception), request.authorizationId(),
                        request.suiteReference(), request.resources().stream()
                                .map(VerifiedExecutionRequest.ResourceExpectation::relativePath).toList());
                throw exception;
            }
            UUID id = request.authorizationId();
            MutableExecution execution = new MutableExecution(id, request.suiteReference(), validatedBaseUrl, request, bundle);
            executions.put(id, execution);
            ExecutionResponse queuedResponse = execution.snapshot();
            try {
                executionExecutor.execute(() -> {
                    try { run(execution); }
                    finally { verifiedSlots.release(); }
                });
                submitted = true;
            } catch (RejectedExecutionException exception) {
                executions.remove(id);
                execution.discardBundle();
                throw new ExecutionCapacityException();
            }
            return queuedResponse;
        } finally {
            if (!submitted) verifiedSlots.release();
        }
    }

    private void requireCertifiedExecutionImage(String expectedDigest) {
        if (!java.util.Objects.equals(properties.getImageDigest(), expectedDigest))
            throw new VerifiedBundleException("image_pinning", "CERTIFIED_IMAGE_DIGEST_MISMATCH",
                    "Verified execution image is not pinned to the certified digest");
        imageVerifier.requireExecutableCertifiedImage(properties.getImage(), properties.getImageDigest());
    }

    private String causeType(Throwable exception) {
        Throwable cause = exception.getCause();
        while (cause != null && cause.getCause() != null) cause = cause.getCause();
        return cause == null ? "none" : cause.getClass().getSimpleName();
    }

    public ExecutionResponse get(UUID id) {
        MutableExecution execution = executions.get(id);
        return execution == null ? reportIntegrity.recoveredExecution(id) : execution.snapshot();
    }

    public Resource report(UUID id, ReportType reportType) {
        return reportIntegrity.verifiedReport(id, reportType);
    }

    Path validateSuite(String suite) {
        if (suite == null || !SAFE_SUITE.matcher(suite).matches()
                || suite.matches("scenario-[0-9a-f]{32}\\.robot")) {
            throw new InvalidSuiteException("Nom de suite Robot invalide");
        }
        Path testsDirectory = properties.getE2eDirectory()
                .toAbsolutePath().normalize().resolve("tests").normalize();
        Path suitePath = testsDirectory.resolve(suite).normalize();
        if (!suitePath.getParent().equals(testsDirectory) || !Files.isRegularFile(suitePath)) {
            throw new InvalidSuiteException("Suite Robot non autorisee ou absente");
        }
        return suitePath;
    }

    String validateBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.length() > 500) throw new InvalidSuiteException("URL cible invalide");
        try {
            java.net.URI uri = new java.net.URI(baseUrl).normalize();
            if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                    || uri.getFragment() != null) {
                throw new InvalidSuiteException("URL cible invalide");
            }
            return uri.toASCIIString();
        } catch (java.net.URISyntaxException exception) {
            throw new InvalidSuiteException("URL cible invalide");
        }
    }

    private void run(MutableExecution execution) {
        execution.running();
        Path resultDirectory = properties.getResultsDirectory()
                .toAbsolutePath().normalize().resolve(execution.id.toString());
        try {
            DockerExecutionResult result;
            if (execution.verifiedRequest != null) {
                verifiedAuthorizer.requireStillValid(execution.verifiedRequest);
                result = robotExecutor.executeVerified(execution.id, execution.suite, execution.baseUrl,
                        resultDirectory, execution.bundle());
            } else {
                result = robotExecutor.execute(execution.id, execution.suite, execution.baseUrl, resultDirectory);
            }
            if (result.timedOut()) {
                execution.complete(ExecutionStatus.TIMED_OUT, null, "Timeout d execution Robot");
            } else if (execution.verifiedRequest != null
                    && Integer.valueOf(com.scholarmba.robotrunner.docker.DockerRobotExecutor.BUNDLE_VERIFICATION_EXIT_CODE)
                    .equals(result.exitCode())) {
                execution.complete(ExecutionStatus.ERROR, result.exitCode(), "Echec de verification du bundle");
            } else if (Integer.valueOf(0).equals(result.exitCode())) {
                execution.complete(ExecutionStatus.PASSED, result.exitCode(), "Execution Robot reussie");
            } else {
                execution.complete(ExecutionStatus.FAILED, result.exitCode(), "Echec du test Robot");
            }
        } catch (Exception exception) {
            execution.complete(ExecutionStatus.ERROR, null, "Erreur de lancement Docker");
        } finally {
            execution.discardBundle();
            reportIntegrity.seal(execution.snapshot());
        }
    }

    private MutableExecution find(UUID id) {
        MutableExecution execution = executions.get(id);
        if (execution == null) {
            throw new ExecutionNotFoundException();
        }
        return execution;
    }

    private static final class MutableExecution {
        private final UUID id;
        private final String suite;
        private final String baseUrl;
        private final Instant queuedAt = Instant.now();
        private ExecutionStatus status = ExecutionStatus.QUEUED;
        private Instant startedAt;
        private Instant finishedAt;
        private Integer exitCode;
        private String message = "Execution en attente";
        private final VerifiedExecutionRequest verifiedRequest;
        private byte[] verifiedBundle;

        private MutableExecution(UUID id, String suite, String baseUrl) {
            this(id, suite, baseUrl, null, null);
        }

        private MutableExecution(UUID id, String suite, String baseUrl,
                                 VerifiedExecutionRequest verifiedRequest, byte[] verifiedBundle) {
            this.id = id;
            this.suite = suite;
            this.baseUrl = baseUrl;
            this.verifiedRequest = verifiedRequest;
            this.verifiedBundle = verifiedBundle == null ? null : verifiedBundle.clone();
        }

        private synchronized void running() {
            status = ExecutionStatus.RUNNING;
            startedAt = Instant.now();
            message = "Execution Robot en cours";
        }

        private synchronized void complete(ExecutionStatus value, Integer code, String resultMessage) {
            status = value;
            exitCode = code;
            finishedAt = Instant.now();
            message = resultMessage;
        }

        private synchronized ExecutionResponse snapshot() {
            return new ExecutionResponse(
                    id, suite, status, queuedAt, startedAt, finishedAt, exitCode, message
            );
        }

        private synchronized byte[] bundle() {
            if (verifiedBundle == null) throw new IllegalStateException("Verified bundle unavailable");
            return verifiedBundle.clone();
        }

        private synchronized void discardBundle() { verifiedBundle = null; }
    }
}
