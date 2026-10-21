package com.scholarmba.ai.robot.catalog.certification;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class CertificationRepositoryTest {

    @Test
    void bindsTimestamptzParametersAsUtcOffsetDateTimesWithoutChangingTheInstant() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CertificationRepository repository = new CertificationRepository(jdbc);
        Instant verifiedAt = Instant.parse("2026-10-17T12:34:56.123456789Z");
        Instant expiresAt = Instant.parse("2026-10-17T12:49:56.987654321Z");

        repository.insert(UUID.randomUUID(), UUID.randomUUID(), 3L, "a".repeat(64), "runner", "1",
                "sha256:" + "b".repeat(64), "key", verifiedAt, expiresAt, "nonce", "c".repeat(64),
                "signature", "{\"valid\":true}");

        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(anyString(), parameters.capture());

        Object[] values = parameters.getValue();
        assertThat(values[8]).isInstanceOf(OffsetDateTime.class)
                .isEqualTo(verifiedAt.atOffset(ZoneOffset.UTC));
        assertThat(values[9]).isInstanceOf(OffsetDateTime.class)
                .isEqualTo(expiresAt.atOffset(ZoneOffset.UTC));
    }
}
