package com.publicissapient.triage.notification.channel;

import com.publicissapient.triage.notification.domain.Notification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Always-on channel that writes the notification to the service log. */
@Component
public final class LogNotifier implements Notifier {

    private static final Logger log = LoggerFactory.getLogger(LogNotifier.class);

    @Override
    public String channel() {
        return "log";
    }

    @Override
    public void send(Notification n) {
        log.info("Notification incidentId={} type={} severity={} title=\"{}\" body=\"{}\"",
                n.incidentId(), n.eventType(), n.severity(), n.title(), n.body());
    }
}
