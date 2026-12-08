package com.publicissapient.triage.notification.channel;

import com.publicissapient.triage.notification.domain.Notification;

/** Observer of notifications: a new channel is a new bean of this type. */
public interface Notifier {

    /** Stable name of the channel, as written to the delivery log. */
    String channel();

    /** Delivers the notification; throws a runtime exception when it cannot. */
    void send(Notification n);
}
