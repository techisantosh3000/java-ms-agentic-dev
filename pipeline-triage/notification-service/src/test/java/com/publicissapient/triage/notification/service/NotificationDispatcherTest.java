package com.publicissapient.triage.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.notification.channel.DeliveryAttempts;
import com.publicissapient.triage.notification.channel.Notifier;
import com.publicissapient.triage.notification.domain.DeliveryStatus;
import com.publicissapient.triage.notification.domain.Notification;
import com.publicissapient.triage.notification.domain.NotificationDelivery;
import com.publicissapient.triage.notification.persistence.NotificationDeliveryRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class NotificationDispatcherTest {

    private final Notification notification = new Notification(
            UUID.randomUUID(), Topics.INCIDENT_OPENED, "title", "body", Severity.LOW);
    private final NotificationDeliveryRepository deliveries = mock(NotificationDeliveryRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);

    private static Notifier notifier(String channel) {
        var notifier = mock(Notifier.class);
        when(notifier.channel()).thenReturn(channel);
        return notifier;
    }

    private List<NotificationDelivery> deliver(Notifier... notifiers) {
        new NotificationDispatcher(List.of(notifiers), deliveries, events)
                .onNotificationRequested(new NotificationRequested(notification));
        var saved = ArgumentCaptor.forClass(NotificationDelivery.class);
        verify(deliveries, times(notifiers.length)).save(saved.capture());
        return saved.getAllValues();
    }

    @Test
    void dispatchPublishesAnApplicationEvent() {
        new NotificationDispatcher(List.of(), deliveries, events).dispatch(notification);

        verify(events).publishEvent(new NotificationRequested(notification));
    }

    @Test
    void aFailingChannelDoesNotStopTheOthers() {
        var failing = notifier("slack");
        var working = notifier("log");
        doThrow(new IllegalStateException("down")).when(failing).send(any());

        var saved = deliver(failing, working);

        verify(working).send(notification);
        assertThat(saved)
                .extracting(NotificationDelivery::getChannel, NotificationDelivery::getStatus,
                        NotificationDelivery::getAttempts)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("slack", DeliveryStatus.FAILED, 1),
                        org.assertj.core.groups.Tuple.tuple("log", DeliveryStatus.SENT, 1));
        assertThat(saved).allSatisfy(delivery -> {
            assertThat(delivery.getIncidentId()).isEqualTo(notification.incidentId());
            assertThat(delivery.getEventType()).isEqualTo(Topics.INCIDENT_OPENED);
            assertThat(delivery.getCreatedAt()).isNotNull();
        });
        assertThat(saved.get(0).getSentAt()).isNull();
        assertThat(saved.get(1).getSentAt()).isNotNull();
    }

    @Test
    void theAttemptsRecordedByAChannelAreLoggedForThatChannelOnly() {
        var retrying = notifier("slack");
        var working = notifier("log");
        doAnswer(invocation -> {
            DeliveryAttempts.record();
            DeliveryAttempts.record();
            DeliveryAttempts.record();
            throw new IllegalStateException("down");
        }).when(retrying).send(any());

        var saved = deliver(retrying, working);

        assertThat(saved).extracting(NotificationDelivery::getAttempts).containsExactly(3, 1);
    }

    @Test
    void thePublishedEventReachesTheListener() {
        var channel = notifier("log");
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(Notifier.class, () -> channel);
            context.registerBean(NotificationDeliveryRepository.class, () -> deliveries);
            context.register(NotificationDispatcher.class);
            context.refresh();

            context.getBean(NotificationDispatcher.class).dispatch(notification);
        }

        verify(channel).send(notification);
        verify(deliveries).save(any(NotificationDelivery.class));
    }
}
