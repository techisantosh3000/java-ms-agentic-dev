package com.publicissapient.triage.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The pool settings of application.yml as bound to the data source (docs/DB_TUNING.md). Opens no connection. */
class DataSourceSettingsTest {

    @Test
    void bindsThePoolAndTimeoutSettings() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
                .run(context -> {
                    var pool = context.getBean(HikariDataSource.class);
                    assertThat(pool.getMaximumPoolSize()).isEqualTo(5);
                    assertThat(pool.getMinimumIdle()).isEqualTo(2);
                    assertThat(pool.getConnectionTimeout()).isEqualTo(5_000);
                    assertThat(pool.getIdleTimeout()).isEqualTo(600_000);
                    assertThat(pool.getMaxLifetime()).isEqualTo(1_740_000);
                    assertThat(pool.getConnectionInitSql()).isEqualTo("SET statement_timeout = 30000");
                });
    }
}
