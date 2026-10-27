package com.scholarmba.robotrunner.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.docker.DockerExecutionResult;
import com.scholarmba.robotrunner.docker.DockerRobotExecutor;
import com.scholarmba.robotrunner.docker.RobotExecutor;
import com.scholarmba.robotrunner.model.ExecutionStatus;
import com.scholarmba.robotrunner.model.VerifiedExecutionBundle;
import com.scholarmba.robotrunner.model.VerifiedExecutionRequest;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VerifiedRobotExecutionServiceTest {
    @TempDir Path root;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private RobotRunnerProperties properties;
    private byte[] suite;
    private byte[] resource;

    @BeforeEach
    void setUp() throws Exception {
        Files.createDirectories(root.resolve("e2e/tests"));
        Files.createDirectories(root.resolve("e2e/resources"));
        Files.createDirectories(root.resolve("results"));
        suite = "*** Settings ***\nResource    ../resources/common.robot\n".getBytes(StandardCharsets.UTF_8);
        resource = "*** Keywords ***\nSafe\n    No Operation\n".getBytes(StandardCharsets.UTF_8);
        Files.write(root.resolve("e2e/tests/scenario.robot"), suite);
        Files.write(root.resolve("e2e/resources/common.robot"), resource);
        properties = new RobotRunnerProperties();
        properties.setE2eDirectory(root.resolve("e2e"));
        properties.setResultsDirectory(root.resolve("results"));
        properties.setAuthToken("verified-service-secret");
        properties.setImageDigest("sha256:" + "f".repeat(64));
        properties.setImage("robot@" + properties.getImageDigest());
    }

    @Test
    void queuedLaunchUsesCapturedBytesEvenWhenSourceFilesAreReplaced() throws Exception {
        RobotExecutor robot = mock(RobotExecutor.class);
        when(robot.executeVerified(any(), anyString(), anyString(), any(), any())).thenReturn(new DockerExecutionResult(0, false, "ok"));
        CapturingExecutor queue = new CapturingExecutor();
        RobotExecutionService service = service(robot, queue);
        VerifiedExecutionRequest request = signed(UUID.randomUUID());

        var queued = service.startVerified(request);
        Files.writeString(root.resolve("e2e/tests/scenario.robot"), "substituted");
        Files.writeString(root.resolve("e2e/resources/common.robot"), "substituted");
        queue.run();

        var bundle = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(robot).executeVerified(eq(queued.id()), eq("scenario.robot"), eq("http://web"), any(), bundle.capture());
        VerifiedExecutionBundle captured = json.readValue(bundle.getValue(), VerifiedExecutionBundle.class);
        assertThat(java.util.Base64.getDecoder().decode(captured.suite().base64Content())).isEqualTo(suite);
        assertThat(service.get(queued.id()).status()).isEqualTo(ExecutionStatus.PASSED);
        assertThatThrownBy(() -> service.startVerified(request))
                .isInstanceOfSatisfying(VerifiedAuthorizationException.class,
                        exception -> assertThat(exception.replay()).isTrue());
    }

    @Test
    void containerVerificationFailureAndRunnerFailureNeverBecomePassed() throws Exception {
        RobotExecutor verificationFailure = mock(RobotExecutor.class);
        when(verificationFailure.executeVerified(any(), anyString(), anyString(), any(), any()))
                .thenReturn(new DockerExecutionResult(DockerRobotExecutor.BUNDLE_VERIFICATION_EXIT_CODE, false, "rejected"));
        CapturingExecutor firstQueue = new CapturingExecutor();
        RobotExecutionService first = service(verificationFailure, firstQueue);
        var firstExecution = first.startVerified(signed(UUID.randomUUID()));
        firstQueue.run();
        assertThat(first.get(firstExecution.id()).status()).isEqualTo(ExecutionStatus.ERROR);

        RobotExecutor unavailable = mock(RobotExecutor.class);
        when(unavailable.executeVerified(any(), anyString(), anyString(), any(), any())).thenThrow(new java.io.IOException("down"));
        CapturingExecutor secondQueue = new CapturingExecutor();
        RobotExecutionService second = service(unavailable, secondQueue);
        var secondExecution = second.startVerified(signed(UUID.randomUUID()));
        secondQueue.run();
        assertThat(second.get(secondExecution.id()).status()).isEqualTo(ExecutionStatus.ERROR);
    }

    private RobotExecutionService service(RobotExecutor robot, Executor queue) {
        return new RobotExecutionService(robot, properties, queue, new VerifiedRequestAuthorizer(properties),
                new VerifiedBundleSnapshotter(properties, json), new ReportIntegrityService(properties, json),
                new DockerExecutionImageVerifier(json, reference -> "[\"" + reference + "\"]"));
    }

    @Test
    void springWiresProductionConstructors() {
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withBean(RobotRunnerProperties.class, () -> properties)
                .withBean(ObjectMapper.class, () -> json)
                .withBean(RobotExecutor.class, () -> mock(RobotExecutor.class))
                .withBean("robotExecutionExecutor", Executor.class, () -> Runnable::run)
                .withUserConfiguration(RobotExecutionService.class, VerifiedRequestAuthorizer.class,
                        VerifiedBundleSnapshotter.class, ReportIntegrityService.class,
                        DockerExecutionImageVerifier.class)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(RobotExecutionService.class));
    }

    @Test
    void rejectsWrongImageAndHistoricalBypassBeforeLaunching() throws Exception {
        RobotExecutor robot = mock(RobotExecutor.class);
        properties.setImage("edupilot-robot-framework:18.9.1");
        properties.setImageDigest("sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f");
        assertThatThrownBy(() -> service(robot, Runnable::run).startVerified(signed(UUID.randomUUID())))
                .isInstanceOfSatisfying(VerifiedBundleException.class, exception -> {
                    assertThat(exception.stage()).isEqualTo("image_resolution");
                    assertThat(exception.reasonCode()).isEqualTo("IMAGE_REFERENCE_NOT_PINNED");
                });

        properties.setImageDigest("sha256:" + "f".repeat(64));
        properties.setImage("robot:mutable-tag");
        assertThatThrownBy(() -> service(robot, Runnable::run).startVerified(signed(UUID.randomUUID())))
                .isInstanceOf(VerifiedBundleException.class);
        properties.setImage("robot@sha256:" + "a".repeat(64));
        assertThatThrownBy(() -> service(robot, Runnable::run).startVerified(signed(UUID.randomUUID())))
                .isInstanceOf(VerifiedBundleException.class);
        String reserved = "scenario-" + "a".repeat(32) + ".robot";
        Files.write(root.resolve("e2e/tests").resolve(reserved), suite);
        assertThatThrownBy(() -> service(robot, Runnable::run).start(reserved, "http://web"))
                .isInstanceOf(InvalidSuiteException.class);
        verifyNoInteractions(robot);
    }

    @Test
    void structuredRejectionLogsIdentifyImageAndCaptureStageWithoutLoggingSecrets() throws Exception {
        RobotExecutor robot = mock(RobotExecutor.class);
        Logger logger = (Logger) LoggerFactory.getLogger(RobotExecutionService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            properties.setImage("robot:mutable-tag");
            assertThatThrownBy(() -> service(robot, Runnable::run).startVerified(signed(UUID.randomUUID())))
                    .isInstanceOfSatisfying(VerifiedBundleException.class, exception -> {
                        assertThat(exception.stage()).isEqualTo("image_resolution");
                        assertThat(exception.reasonCode()).isEqualTo("IMAGE_REFERENCE_NOT_PINNED");
                    });

            properties.setImage("robot@" + properties.getImageDigest());
            Files.delete(root.resolve("e2e/tests/scenario.robot"));
            assertThatThrownBy(() -> service(robot, Runnable::run).startVerified(signed(UUID.randomUUID())))
                    .isInstanceOfSatisfying(VerifiedBundleException.class, exception -> {
                        assertThat(exception.stage()).isEqualTo("suite_capture");
                        assertThat(exception.reasonCode()).isEqualTo("FILE_NOT_FOUND");
                    });
        } finally {
            logger.detachAppender(appender);
        }

        String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .collect(java.util.stream.Collectors.joining("\n"));
        assertThat(logs).contains("stage=image_resolution", "reason=IMAGE_REFERENCE_NOT_PINNED",
                "stage=suite_capture", "reason=FILE_NOT_FOUND", "suiteReference=scenario.robot");
        assertThat(logs).doesNotContain("verified-service-secret", "signature", "HMAC");
        verifyNoInteractions(robot);
    }

    @Test
    void boundsQueuedSnapshotsAndReleasesCapacityAfterCompletion() throws Exception {
        properties.setMaxConcurrentExecutions(1);
        var tasks = new java.util.ArrayList<Runnable>();
        RobotExecutor robot = mock(RobotExecutor.class);
        when(robot.executeVerified(any(), anyString(), anyString(), any(), any()))
                .thenReturn(new DockerExecutionResult(0, false, "ok"));
        RobotExecutionService service = service(robot, tasks::add);
        for (int i = 0; i < 5; i++) service.startVerified(signed(UUID.randomUUID()));
        assertThatThrownBy(() -> service.startVerified(signed(UUID.randomUUID())))
                .isInstanceOf(ExecutionCapacityException.class);
        tasks.getFirst().run();
        service.startVerified(signed(UUID.randomUUID()));
        assertThat(tasks).hasSize(6);
    }

    @Test
    void recoversOnlySignedResultsAfterRestart() throws Exception {
        RobotExecutor robot = mock(RobotExecutor.class);
        when(robot.executeVerified(any(), anyString(), anyString(), any(), any())).thenAnswer(call -> {
            Path directory = call.getArgument(3);
            Files.createDirectories(directory);
            Files.writeString(directory.resolve("report.html"), "trusted");
            return new DockerExecutionResult(0, false, "ok");
        });
        var started = service(robot, Runnable::run).startVerified(signed(UUID.randomUUID()));
        RobotExecutionService restarted = service(robot, Runnable::run);
        assertThat(restarted.get(started.id()).status()).isEqualTo(ExecutionStatus.PASSED);
        assertThat(restarted.report(started.id(), com.scholarmba.robotrunner.model.ReportType.REPORT)
                .getContentAsByteArray()).isEqualTo("trusted".getBytes());
        assertThatThrownBy(() -> restarted.get(UUID.randomUUID())).isInstanceOf(ExecutionNotFoundException.class);
    }

    private VerifiedExecutionRequest signed(UUID authorizationId) {
        Instant issued = Instant.now();
        var unsigned = new VerifiedExecutionRequest(1, authorizationId, issued, issued.plusSeconds(25),
                "scenario.robot", sha(suite), suite.length,
                List.of(new VerifiedExecutionRequest.ResourceExpectation("common.robot", sha(resource))),
                properties.getImageDigest(), "http://web", "");
        return new VerifiedExecutionRequest(unsigned.schemaVersion(), unsigned.authorizationId(), unsigned.issuedAt(), unsigned.expiresAt(),
                unsigned.suiteReference(), unsigned.suiteSha256(), unsigned.suiteBytes(), unsigned.resources(),
                unsigned.imageDigest(), unsigned.baseUrl(),
                VerifiedRequestSignature.sign(unsigned, properties.getAuthToken()));
    }

    private static String sha(byte[] value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    private static final class CapturingExecutor implements Executor {
        private Runnable command;
        @Override public void execute(Runnable value) { command = value; }
        void run() { command.run(); }
    }
}
