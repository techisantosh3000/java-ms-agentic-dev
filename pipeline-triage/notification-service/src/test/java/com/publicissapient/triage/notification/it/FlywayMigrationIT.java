package com.publicissapient.triage.notification.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** All migrations apply to an empty database, and a changed checksum is refused by Flyway validate. */
@Testcontainers
class FlywayMigrationIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void migratesAnEmptyDatabaseAndValidatesChecksums() throws Exception {
        var flyway = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("notification")
                .load();

        assertThat(flyway.migrate().migrationsExecuted)
                .isEqualTo(flyway.info().applied().length - 1)
                .isPositive();
        flyway.validate();

        try (var connection = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                var statement = connection.createStatement()) {
            assertThat(statement.executeUpdate(
                            "UPDATE notification.flyway_schema_history SET checksum = checksum + 1"
                                    + " WHERE version = '1'"))
                    .isEqualTo(1);
        }
        assertThatThrownBy(flyway::validate).isInstanceOf(FlywayValidateException.class);
    }
}
