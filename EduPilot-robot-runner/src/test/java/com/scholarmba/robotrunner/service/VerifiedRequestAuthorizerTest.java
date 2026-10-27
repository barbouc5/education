package com.scholarmba.robotrunner.service;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.VerifiedExecutionRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VerifiedRequestAuthorizerTest {
    @TempDir Path results;
    private static final String SECRET = "runner-secret-with-entropy";
    private static final Instant NOW = Instant.parse("2026-10-22T12:00:00Z");

    @Test
    void consumesValidAuthorizationOnceAndKeepsReplayProtectionAcrossRestart() {
        RobotRunnerProperties properties = properties();
        var first = new VerifiedRequestAuthorizer(properties, Clock.fixed(NOW, ZoneOffset.UTC));
        var request = signed(UUID.randomUUID(), NOW, NOW.plusSeconds(20), SECRET);
        first.authorizeAndConsume(request);

        var restarted = new VerifiedRequestAuthorizer(properties, Clock.fixed(NOW.plusSeconds(1), ZoneOffset.UTC));
        assertThatThrownBy(() -> restarted.authorizeAndConsume(request))
                .isInstanceOfSatisfying(VerifiedAuthorizationException.class,
                        exception -> org.assertj.core.api.Assertions.assertThat(exception.replay()).isTrue());
    }

    @Test
    void rejectsMissingIntegrityExpiredAndOverlongAuthorizations() {
        RobotRunnerProperties properties = properties();
        var authorizer = new VerifiedRequestAuthorizer(properties, Clock.fixed(NOW, ZoneOffset.UTC));
        var expired = signed(UUID.randomUUID(), NOW.minusSeconds(25), NOW.minusSeconds(1), SECRET);
        var overlong = signed(UUID.randomUUID(), NOW, NOW.plusSeconds(31), SECRET);
        var badSignature = signed(UUID.randomUUID(), NOW, NOW.plusSeconds(20), "other-secret");

        assertThatThrownBy(() -> authorizer.authorizeAndConsume(expired)).isInstanceOf(VerifiedAuthorizationException.class);
        assertThatThrownBy(() -> authorizer.authorizeAndConsume(overlong)).isInstanceOf(VerifiedAuthorizationException.class);
        assertThatThrownBy(() -> authorizer.authorizeAndConsume(badSignature)).isInstanceOf(VerifiedAuthorizationException.class);
    }

    private RobotRunnerProperties properties() {
        var properties = new RobotRunnerProperties();
        properties.setResultsDirectory(results);
        properties.setAuthToken(SECRET);
        properties.setVerifiedAuthorizationTtl(Duration.ofSeconds(30));
        return properties;
    }

    @Test
    void concurrentReplayHasExactlyOneWinner() throws Exception {
        var request = signed(UUID.randomUUID(), NOW, NOW.plusSeconds(20), SECRET);
        var authorizer = new VerifiedRequestAuthorizer(properties(), Clock.fixed(NOW, ZoneOffset.UTC));
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            var start = new java.util.concurrent.CountDownLatch(1);
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 8; i++) tasks.add(workers.submit(() -> {
                start.await();
                try { authorizer.authorizeAndConsume(request); return true; }
                catch (VerifiedAuthorizationException exception) {
                    org.assertj.core.api.Assertions.assertThat(exception.replay()).isTrue();
                    return false;
                }
            }));
            start.countDown();
            int accepted = 0;
            for (var task : tasks) if (task.get(10, java.util.concurrent.TimeUnit.SECONDS)) accepted++;
            org.assertj.core.api.Assertions.assertThat(accepted).isEqualTo(1);
        }
    }

    private static VerifiedExecutionRequest signed(UUID id, Instant issued, Instant expires, String signingSecret) {
        var unsigned = new VerifiedExecutionRequest(1, id, issued, expires, "scenario.robot", "a".repeat(64), 10,
                List.of(new VerifiedExecutionRequest.ResourceExpectation("common.robot", "b".repeat(64))),
                "sha256:" + "f".repeat(64), "http://web", "");
        return new VerifiedExecutionRequest(unsigned.schemaVersion(), unsigned.authorizationId(), unsigned.issuedAt(),
                unsigned.expiresAt(), unsigned.suiteReference(), unsigned.suiteSha256(), unsigned.suiteBytes(),
                unsigned.resources(), unsigned.imageDigest(), unsigned.baseUrl(), VerifiedRequestSignature.sign(unsigned, signingSecret));
    }
}
