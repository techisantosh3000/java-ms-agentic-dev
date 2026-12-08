package com.publicissapient.triage.gateway.config;

import java.nio.file.Path;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Installs {@link AuditLogSink} from {@code AUDIT_LOG_DIR} and {@code AUDIT_RETENTION_DAYS}. With
 * {@code AUDIT_LOG_REQUIRED=true} (containers) a service that cannot open the file does not start.
 */
@Configuration(proxyBeanMethods = false)
public class AuditLogAutoConfiguration {

    @Bean
    InitializingBean auditLogSink(Environment env) {
        return () -> {
            var directory = env.getProperty("triage.audit.dir",
                    env.getProperty("AUDIT_LOG_DIR", "/var/log/triage/audit"));
            var days = env.getProperty("AUDIT_RETENTION_DAYS", Integer.class, 365);
            if (days < 1) {
                throw new IllegalStateException("AUDIT_RETENTION_DAYS must be at least 1");
            }
            if (!AuditLogSink.install(Path.of(directory), days)) {
                if (env.getProperty("AUDIT_LOG_REQUIRED", Boolean.class, false)) {
                    throw new IllegalStateException("Cannot open the audit log in " + directory);
                }
                LoggerFactory.getLogger(AuditLogAutoConfiguration.class).error(
                        "Audit file unavailable in {}: audit events stay in the application log", directory);
            }
        };
    }
}
