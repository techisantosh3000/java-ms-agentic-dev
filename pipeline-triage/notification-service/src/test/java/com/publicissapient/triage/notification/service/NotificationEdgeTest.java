package com.publicissapient.triage.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.notification.TestData;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class NotificationEdgeTest {

    private final NotificationFormatter formatter = new NotificationFormatter();

    @ParameterizedTest
    @EnumSource(Severity.class)
    void everySeverityIsNamedInTheTitle(Severity severity) {
        var notification = formatter.format(TestData.opened("boom", severity));

        assertThat(notification.title()).contains(severity.name());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "line one\nline two", "quote \" backslash \\ unicode é中"})
    void unusualErrorMessagesStillProduceANotification(String message) {
        var notification = formatter.format(TestData.opened(message, Severity.LOW));

        assertThat(notification.title()).isNotBlank();
        assertThat(notification.body()).isNotBlank();
    }
}
