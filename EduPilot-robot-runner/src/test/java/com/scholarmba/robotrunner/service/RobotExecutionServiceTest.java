package com.scholarmba.robotrunner.service;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.docker.DockerExecutionResult;
import com.scholarmba.robotrunner.docker.RobotExecutor;
import com.scholarmba.robotrunner.model.ExecutionResponse;
import com.scholarmba.robotrunner.model.ExecutionStatus;
import com.scholarmba.robotrunner.model.ReportType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RobotExecutionServiceTest {

    @TempDir
    Path temporaryDirectory;

    private RobotRunnerProperties properties;

    @BeforeEach
    void setUp() throws Exception {
        Path e2e = temporaryDirectory.resolve("e2e");
        Files.createDirectories(e2e.resolve("tests"));
        Files.createDirectories(e2e.resolve("resources"));
        Files.writeString(e2e.resolve("tests/demo.robot"), "*** Test Cases ***\nDemo\n    No Operation\n");
        properties = new RobotRunnerProperties();
        properties.setE2eDirectory(e2e);
        properties.setResultsDirectory(temporaryDirectory.resolve("results"));
        properties.setTimeout(Duration.ofSeconds(30));
        properties.setAuthToken("test-token");
    }

    @Test
    void rejectsInvalidMissingAndTraversingSuiteNames() {
        RobotExecutionService service = service((id, suite, baseUrl, results) -> success(), Runnable::run);

        for (String suite : List.of("../demo.robot", "sub/demo.robot", "demo.txt", "inconnu.robot")) {
            assertThatThrownBy(() -> service.start(suite, "http://web")).isInstanceOf(InvalidSuiteException.class);
        }
    }

    @Test
    void keepsQueuedThenRunningTransitionsObservable() {
        List<Runnable> tasks = new ArrayList<>();
        Executor queuedExecutor = tasks::add;
        RobotExecutionService service = service((id, suite, baseUrl, results) -> success(), queuedExecutor);

        ExecutionResponse queued = service.start("demo.robot", "http://web");
        assertThat(queued.status()).isEqualTo(ExecutionStatus.QUEUED);
        assertThat(service.get(queued.id()).startedAt()).isNull();

        tasks.getFirst().run();
        ExecutionResponse completed = service.get(queued.id());
        assertThat(completed.status()).isEqualTo(ExecutionStatus.PASSED);
        assertThat(completed.startedAt()).isNotNull();
        assertThat(completed.finishedAt()).isNotNull();
        assertThat(completed.exitCode()).isZero();
    }

    @Test
    void mapsDockerExitCodesTimeoutAndLaunchErrors() {
        assertFinalStatus((id, suite, baseUrl, results) -> success(), ExecutionStatus.PASSED, 0);
        // 86 remains a Robot failure count on the historical path, not a verified-bootstrap error.
        assertFinalStatus((id, suite, baseUrl, results) -> new DockerExecutionResult(86, false, "86 failures"),
                ExecutionStatus.FAILED, 86);
        assertFinalStatus(
                (id, suite, baseUrl, results) -> new DockerExecutionResult(3, false, "failure"),
                ExecutionStatus.FAILED,
                3
        );
        assertFinalStatus(
                (id, suite, baseUrl, results) -> new DockerExecutionResult(null, true, "timeout"),
                ExecutionStatus.TIMED_OUT,
                null
        );
        assertFinalStatus(
                (id, suite, baseUrl, results) -> { throw new IllegalStateException("docker absent"); },
                ExecutionStatus.ERROR,
                null
        );
    }

    @Test
    void exposesOnlyWhitelistedReportFileForKnownExecution() throws Exception {
        RobotExecutionService service = service((id, suite, baseUrl, results) -> {
            Files.createDirectories(results);
            Files.writeString(results.resolve("report.html"), "report");
            Files.writeString(results.resolve("secret.txt"), "secret");
            return success();
        }, Runnable::run);
        ExecutionResponse execution = service.start("demo.robot", "http://web");

        assertThat(service.report(execution.id(), ReportType.REPORT).getFilename())
                .isEqualTo("report.html");
        assertThatThrownBy(() -> ReportType.fromPath("../secret.txt"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReportType.fromPath("secret.txt"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void assertFinalStatus(
            RobotExecutor executor,
            ExecutionStatus expectedStatus,
            Integer expectedCode
    ) {
        RobotExecutionService service = service(executor, Runnable::run);
        ExecutionResponse queued = service.start("demo.robot", "http://web");
        ExecutionResponse result = service.get(queued.id());
        assertThat(result.status()).isEqualTo(expectedStatus);
        assertThat(result.exitCode()).isEqualTo(expectedCode);
    }

    private RobotExecutionService service(RobotExecutor executor, Executor taskExecutor) {
        return new RobotExecutionService(executor, properties, taskExecutor);
    }

    private DockerExecutionResult success() {
        return new DockerExecutionResult(0, false, "ok");
    }
}
