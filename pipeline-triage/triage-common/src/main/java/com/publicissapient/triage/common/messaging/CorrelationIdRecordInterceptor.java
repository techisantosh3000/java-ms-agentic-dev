package com.publicissapient.triage.common.messaging;

import com.publicissapient.triage.common.security.TenantContext;
import com.publicissapient.triage.common.audit.AuditLogger;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.stereotype.Component;

/**
 * Binds the {@code X-Correlation-Id} header of the record being consumed to the logging context and removes it again
 * once the record has been dealt with.
 */
@Component
public final class CorrelationIdRecordInterceptor implements RecordInterceptor<String, String> {

    private static final String HEADER = "X-Correlation-Id";
    private static final String MDC_KEY = "correlationId";

    @Override
    public ConsumerRecord<String, String> intercept(
            ConsumerRecord<String, String> record, Consumer<String, String> consumer) {
        var header = record.headers().lastHeader(HEADER);
        if (header == null || header.value() == null) {
            MDC.remove(MDC_KEY);
        } else {
            MDC.put(MDC_KEY, new String(header.value(), StandardCharsets.UTF_8));
        }
        // Restore the producer's tenant; a record without one runs with no tenant and cannot touch tenant data.
        var tenant = record.headers().lastHeader(TenantContext.HEADER);
        TenantContext.set(tenant == null || tenant.value() == null
                ? null : new String(tenant.value(), StandardCharsets.UTF_8));
        return record;
    }

    /** Consuming an event is how the services change state without an HTTP caller, so each result is audited. */
    @Override
    public void success(ConsumerRecord<String, String> record, Consumer<String, String> consumer) {
        AuditLogger.record("event.processed", record.topic() + "/" + record.key(), "success");
    }

    @Override
    public void failure(
            ConsumerRecord<String, String> record, Exception exception, Consumer<String, String> consumer) {
        AuditLogger.record("event.processed", record.topic() + "/" + record.key(), "failure");
    }

    @Override
    public void afterRecord(ConsumerRecord<String, String> record, Consumer<String, String> consumer) {
        MDC.remove(MDC_KEY);
        TenantContext.clear();
    }

    /** Also runs when the poll loop is left through an exception, for example while the error handler re-seeks. */
    @Override
    public void clearThreadState(Consumer<?, ?> consumer) {
        MDC.remove(MDC_KEY);
        TenantContext.clear();
    }
}
