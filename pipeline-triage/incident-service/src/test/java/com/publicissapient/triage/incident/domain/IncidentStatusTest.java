package com.publicissapient.triage.incident.domain;

import static com.publicissapient.triage.incident.domain.IncidentStatus.DIAGNOSED;
import static com.publicissapient.triage.incident.domain.IncidentStatus.DISMISSED;
import static com.publicissapient.triage.incident.domain.IncidentStatus.OPEN;
import static com.publicissapient.triage.incident.domain.IncidentStatus.REMEDIATING;
import static com.publicissapient.triage.incident.domain.IncidentStatus.RESOLVED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class IncidentStatusTest {

    private record Transition(IncidentStatus from, IncidentStatus to) {
    }

    private static final Set<Transition> ALLOWED = Set.of(
            new Transition(OPEN, DIAGNOSED),
            new Transition(OPEN, DISMISSED),
            new Transition(DIAGNOSED, REMEDIATING),
            new Transition(DIAGNOSED, RESOLVED),
            new Transition(DIAGNOSED, DISMISSED),
            new Transition(REMEDIATING, RESOLVED),
            new Transition(REMEDIATING, DISMISSED));

    static Stream<Arguments> allPairs() {
        return Arrays.stream(IncidentStatus.values())
                .flatMap(from -> Arrays.stream(IncidentStatus.values())
                        .map(to -> Arguments.of(from, to, ALLOWED.contains(new Transition(from, to)))));
    }

    @ParameterizedTest(name = "{0} -> {1} allowed: {2}")
    @MethodSource("allPairs")
    void onlyContractTransitionsAreAllowed(IncidentStatus from, IncidentStatus to, boolean allowed) {
        assertThat(from.canTransitionTo(to)).isEqualTo(allowed);
    }

    @ParameterizedTest
    @EnumSource(IncidentStatus.class)
    void onlyResolvedAndDismissedAreTerminal(IncidentStatus status) {
        assertThat(status.isTerminal()).isEqualTo(status == RESOLVED || status == DISMISSED);
    }
}
