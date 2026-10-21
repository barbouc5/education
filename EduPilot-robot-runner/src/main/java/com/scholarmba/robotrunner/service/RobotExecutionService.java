package com.scholarmba.robotrunner.service;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.docker.DockerExecutionResult;
import com.scholarmba.robotrunner.docker.RobotExecutor;
import com.scholarmba.robotrunner.model.ExecutionResponse;
import com.scholarmba.robotrunner.model.ExecutionStatus;
import com.scholarmba.robotrunner.model.ReportType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;

@Service
public class RobotExecutionService {

    private static final Pattern SAFE_SUITE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,121}\\.robot");

    private final RobotExecutor robotExecutor;
    private final RobotRunnerProperties properties;
    private final Executor executionExecutor;
    private final ConcurrentHashMap<UUID, MutableExecution> executions = new ConcurrentHashMap<>();

    public RobotExecutionService(
            RobotExecutor robotExecutor,
            RobotRunnerProperties properties,
            @Qualifier("robotExecutionExecutor") Executor executionExecutor
    ) {
        this.robotExecutor = robotExecutor;
        this.properties = properties;
        this.executionExecutor = executionExecutor;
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

    public ExecutionResponse get(UUID id) {
        return find(id).snapshot();
    }

    public Resource report(UUID id, ReportType reportType) {
        find(id);
        Path executionDirectory = properties.getResultsDirectory()
                .toAbsolutePath().normalize().resolve(id.toString()).normalize();
        Path report = executionDirectory.resolve(reportType.fileName()).normalize();
        if (!report.startsWith(executionDirectory) || !Files.isRegularFile(report)) {
            throw new ExecutionNotFoundException();
        }
        return new FileSystemResource(report);
    }

    Path validateSuite(String suite) {
        if (suite == null || !SAFE_SUITE.matcher(suite).matches()) {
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
            DockerExecutionResult result = robotExecutor.execute(
                    execution.id,
                    execution.suite,
                    execution.baseUrl,
                    resultDirectory
            );
            if (result.timedOut()) {
                execution.complete(ExecutionStatus.TIMED_OUT, null, "Timeout d execution Robot");
            } else if (Integer.valueOf(0).equals(result.exitCode())) {
                execution.complete(ExecutionStatus.PASSED, result.exitCode(), "Execution Robot reussie");
            } else {
                execution.complete(ExecutionStatus.FAILED, result.exitCode(), "Echec du test Robot");
            }
        } catch (Exception exception) {
            execution.complete(ExecutionStatus.ERROR, null, "Erreur de lancement Docker");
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

        private MutableExecution(UUID id, String suite, String baseUrl) {
            this.id = id;
            this.suite = suite;
            this.baseUrl = baseUrl;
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
    }
}
