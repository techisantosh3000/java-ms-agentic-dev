package com.publicissapient.triage.notification.channel;

/** Slack refused the request itself (for example a revoked webhook), so repeating it cannot help. */
public final class SlackRejectedException extends SlackDeliveryException {

    public SlackRejectedException(String message) {
        super(message);
    }
}
