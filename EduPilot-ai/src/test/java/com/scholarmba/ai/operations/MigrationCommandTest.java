package com.scholarmba.ai.operations;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class MigrationCommandTest {
    @Test void validationNeverMigratesOrCleans() {
        var flyway = mock(Flyway.class); MigrationCommand.execute(flyway, "validate");
        verify(flyway).validate(); verifyNoMoreInteractions(flyway);
    }
    @Test void migrationValidatesBeforeAndAfter() {
        var flyway = mock(Flyway.class); MigrationCommand.execute(flyway, "migrate");
        var order = inOrder(flyway); order.verify(flyway).validate(); order.verify(flyway).migrate(); order.verify(flyway).validate();
        verifyNoMoreInteractions(flyway);
    }
    @Test void incompatibleHistoryStopsBeforeMigration() {
        var flyway = mock(Flyway.class); doThrow(new IllegalStateException("checksum mismatch")).when(flyway).validate();
        assertThatThrownBy(() -> MigrationCommand.execute(flyway, "migrate")).isInstanceOf(IllegalStateException.class);
        verify(flyway, never()).migrate();
    }
}
