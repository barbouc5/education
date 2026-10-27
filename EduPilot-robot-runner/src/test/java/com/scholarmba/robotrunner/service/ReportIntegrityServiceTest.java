package com.scholarmba.robotrunner.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.ExecutionResponse;
import com.scholarmba.robotrunner.model.ExecutionStatus;
import com.scholarmba.robotrunner.model.ReportType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportIntegrityServiceTest {
    @TempDir Path results;

    @Test
    void servesACompleteSignedReportAfterRestartAndRejectsAlteration() throws Exception {
        RobotRunnerProperties properties = properties();
        UUID id = UUID.randomUUID();
        Path directory = Files.createDirectories(results.resolve(id.toString()));
        Files.writeString(directory.resolve("report.html"), "trusted-report");
        Instant started = Instant.now();
        new ReportIntegrityService(properties, mapper()).seal(new ExecutionResponse(id, "scenario.robot",
                ExecutionStatus.PASSED, started.minusSeconds(1), started, started.plusSeconds(1), 0, "ok"));

        var restarted = new ReportIntegrityService(properties, mapper());
        assertThat(restarted.verifiedReport(id, ReportType.REPORT).getContentAsByteArray())
                .isEqualTo("trusted-report".getBytes());
        Files.writeString(directory.resolve("report.html"), "altered-report");
        assertThatThrownBy(() -> restarted.verifiedReport(id, ReportType.REPORT))
                .isInstanceOf(ExecutionNotFoundException.class);
    }

    @Test
    void neverTrustsPresenceWithoutTerminalEvidence() throws Exception {
        RobotRunnerProperties properties = properties();
        UUID id = UUID.randomUUID();
        Path directory = Files.createDirectories(results.resolve(id.toString()));
        Files.writeString(directory.resolve("report.html"), "orphan");
        var service = new ReportIntegrityService(properties, mapper());
        assertThatThrownBy(() -> service.verifiedReport(id, ReportType.REPORT))
                .isInstanceOf(ExecutionNotFoundException.class);
    }

    private RobotRunnerProperties properties() {
        var properties = new RobotRunnerProperties();
        properties.setResultsDirectory(results);
        properties.setAuthToken("report-integrity-secret");
        return properties;
    }

    @Test
    void refusesMissingTruncatedAndSymlinkReportsOrAlteredManifest() throws Exception {
        var properties = properties();
        UUID id = UUID.randomUUID();
        Path directory = Files.createDirectories(results.resolve(id.toString()));
        Files.writeString(directory.resolve("report.html"), "complete");
        Instant now = Instant.now();
        var service = new ReportIntegrityService(properties, mapper());
        service.seal(new ExecutionResponse(id, "scenario.robot", ExecutionStatus.PASSED,
                now, now, now, 0, "ok"));
        assertThatThrownBy(() -> service.verifiedReport(id, ReportType.OUTPUT)).isInstanceOf(ExecutionNotFoundException.class);
        Files.writeString(directory.resolve("report.html"), "com");
        assertThatThrownBy(() -> service.verifiedReport(id, ReportType.REPORT)).isInstanceOf(ExecutionNotFoundException.class);
        Files.delete(directory.resolve("report.html"));
        assertThatThrownBy(() -> service.verifiedReport(id, ReportType.REPORT)).isInstanceOf(ExecutionNotFoundException.class);
        Path outside = Files.writeString(results.resolve("outside.html"), "complete");
        Files.createSymbolicLink(directory.resolve("report.html"), outside);
        assertThatThrownBy(() -> service.verifiedReport(id, ReportType.REPORT)).isInstanceOf(ExecutionNotFoundException.class);
        Files.writeString(directory.resolve(".edupilot-result-integrity.json"), "{}");
        assertThatThrownBy(() -> service.recoveredExecution(id)).isInstanceOf(ExecutionNotFoundException.class);
    }
    private ObjectMapper mapper() { return new ObjectMapper().findAndRegisterModules(); }
}
