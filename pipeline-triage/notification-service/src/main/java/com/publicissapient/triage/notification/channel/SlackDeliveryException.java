package com.publicissapient.triage.notification.channel;

/**
 * Slack did not accept a message and a later attempt may succeed. It deliberately carries no cause: the HTTP
 * client's messages contain the webhook URL, which is a secret.
 */
public class SlackDeliveryException extends RuntimeException {

    public SlackDeliveryException(String message) {
        super(message);
    }
}
