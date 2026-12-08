package com.publicissapient.triage.diagnosis.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** docs/MIGRATIONS.md: rows survive the latest migration, and a mistake is corrected by a further migration. */
@Testcontainers
class ForwardFixMigrationIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    /** The row is written for the schema before the latest migration; a new migration may need new columns here. */
    private static final String INSERT = """
            INSERT INTO diagnosis.diagnosis (id, incident_id, fingerprint, orchestrator, pipeline_id, task_id, run_id,
                error_message, category,
                confidence, source, explanation, created_at)
            VALUES (gen_random_uuid(), gen_random_uuid(), repeat('a', 64), 'AIRFLOW', 'orders',
                'load', 'r1', 'boom', 'UNKNOWN',
                0.9, 'RULE', 'why', now())""";

    @Test
    void rowsSurviveTheLatestMigrationAndACorrectiveMigrationFixesForward() throws SQLException {
        var versions = Arrays.stream(flyway(MigrationVersion.LATEST, "classpath:db/migration").info().pending())
                .map(info -> info.getVersion())
                .toList();
        var previous = versions.get(versions.size() - 2);

        flyway(previous, "classpath:db/migration").migrate();
        execute(INSERT);

        assertThat(flyway(MigrationVersion.LATEST, "classpath:db/migration").migrate().migrationsExecuted)
                .isEqualTo(1);
        assertThat(row()).isEqualTo("orders|0.9000|default|63");

        var corrected = flyway(MigrationVersion.LATEST, "classpath:db/migration", "classpath:db/corrective");
        assertThat(corrected.migrate().migrationsExecuted).isEqualTo(1);
        corrected.validate();
        assertThat(row()).isEqualTo("orders|0.9000|acme|100");
    }

    @Test
    void pooledConnectionsCarryTheConfiguredStatementTimeout() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword())
                .run(context -> {
                    try (var connection = context.getBean(HikariDataSource.class).getConnection()) {
                        assertThat(query(connection, "SHOW statement_timeout")).isEqualTo("30s");
                    }
                });
    }

    private static Flyway flyway(MigrationVersion target, String... locations) {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("diagnosis")
                .locations(locations)
                .target(target)
                .load();
    }

    /** The one row's data, its tenant and the width of the tenant column; fails when the row is gone. */
    private static String row() throws SQLException {
        try (var connection = connect()) {
            assertThat(query(connection, "SELECT count(*) FROM diagnosis.diagnosis")).isEqualTo("1");
            return query(connection, """
                    SELECT concat_ws('|', pipeline_id, confidence, tenant_id,
                        (SELECT character_maximum_length
                            FROM information_schema.columns
                            WHERE table_schema = 'diagnosis' AND table_name = 'diagnosis'
                                AND column_name = 'tenant_id'))
                    FROM diagnosis.diagnosis""");
        }
    }

    private static String query(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            assertThat(result.next()).isTrue();
            return result.getString(1);
        }
    }

    private static void execute(String sql) throws SQLException {
        try (var connection = connect(); var statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
