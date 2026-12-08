package com.publicissapient.triage.notification.service;

import com.publicissapient.triage.notification.channel.DeliveryAttempts;
import com.publicissapient.triage.notification.channel.Notifier;
import com.publicissapient.triage.notification.domain.Notification;
import com.publicissapient.triage.notification.domain.NotificationDelivery;
import com.publicissapient.triage.notification.persistence.NotificationDeliveryRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Fans a notification out to every {@link Notifier} and logs each delivery. The application event listener is
 * synchronous, so deliveries are saved in the caller's transaction.
 */
@Component
public final class NotificationDispatcher {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

    private final List<Notifier> notifiers;
    private final NotificationDeliveryRepository deliveries;
    private final ApplicationEventPublisher events;

    public NotificationDispatcher(
            List<Notifier> notifiers,
            NotificationDeliveryRepository deliveries,
            ApplicationEventPublisher events) {
        this.notifiers = List.copyOf(notifiers);
        this.deliveries = deliveries;
        this.events = events;
    }

    public void dispatch(Notification notification) {
        events.publishEvent(new NotificationRequested(notification));
    }

    @EventListener
    public void onNotificationRequested(NotificationRequested requested) {
        for (var notifier : notifiers) {
            deliveries.save(deliver(notifier, requested.notification()));
        }
    }

    /** A failing channel is recorded, not propagated, so that the remaining channels are still served. */
    private NotificationDelivery deliver(Notifier notifier, Notification notification) {
        var channel = notifier.channel();
        // Discard anything an earlier caller left on this thread.
        DeliveryAttempts.takeCount();
        try {
            notifier.send(notification);
            return NotificationDelivery.sent(notification, channel, attempts());
        } catch (RuntimeException e) {
            var attempts = attempts();
            // The exception message is left out: a client library may put a secret URL into it.
            log.warn("Notification delivery failed channel={} incidentId={} type={} attempts={} error={}",
                    channel, notification.incidentId(), notification.eventType(), attempts,
                    e.getClass().getSimpleName());
            return NotificationDelivery.failed(notification, channel, attempts);
        }
    }

    /** A channel that records nothing was tried once. */
    private static int attempts() {
        return Math.max(1, DeliveryAttempts.takeCount());
    }
}
