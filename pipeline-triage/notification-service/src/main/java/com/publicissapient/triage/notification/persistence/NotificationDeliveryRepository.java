package com.publicissapient.triage.notification.persistence;

import com.publicissapient.triage.notification.domain.NotificationDelivery;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationDeliveryRepository extends JpaRepository<NotificationDelivery, UUID> {
}
