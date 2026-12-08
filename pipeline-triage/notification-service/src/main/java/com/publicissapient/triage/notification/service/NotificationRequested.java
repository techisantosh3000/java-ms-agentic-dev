package com.publicissapient.triage.notification.service;

import com.publicissapient.triage.notification.domain.Notification;

/** Application event: a notification is to be delivered to every channel. */
public record NotificationRequested(Notification notification) {
}
