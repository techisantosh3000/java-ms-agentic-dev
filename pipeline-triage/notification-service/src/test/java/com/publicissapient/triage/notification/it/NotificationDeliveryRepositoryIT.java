package com.publicissapient.triage.notification.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.common.security.TenantContext;
import com.publicissapient.triage.notification.domain.Notification;
import com.publicissapient.triage.notification.domain.NotificationDelivery;
import com.publicissapient.triage.notification.persistence.NotificationDeliveryRepository;
import com.publicissapient.triage.notification.persistence.TenantResolver;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The delivery repository on an empty database built by Flyway, including tenant isolation. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TenantResolver.class)
// No test-wide transaction: the tenant is read when a session opens, so each call needs its own.
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class NotificationDeliveryRepositoryIT {

    @Container
    @ServiceConnection
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private NotificationDeliveryRepository deliveries;

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void aTenantReadsItsOwnDeliveryAndNotAnotherTenants() {
        TenantContext.set("tenant-a");
        var notification = new Notification(UUID.randomUUID(), "incident.opened", "title", "body", Severity.HIGH);
        var saved = deliveries.save(NotificationDelivery.sent(notification, "log", 1));

        assertThat(deliveries.findById(saved.getId())).isPresent();

        TenantContext.set("tenant-b");
        assertThat(deliveries.findById(saved.getId())).isEmpty();
    }
}
