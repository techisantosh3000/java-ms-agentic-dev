package com.publicissapient.triage.incident.bdd;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.incident.domain.Incident;
import com.publicissapient.triage.incident.persistence.IncidentRepository;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Map-backed fake of the repository methods the incident service uses. */
final class InMemoryIncidentRepository {

    private final Map<UUID, Incident> rows = new LinkedHashMap<>();
    private final IncidentRepository repository = mock(IncidentRepository.class);

    InMemoryIncidentRepository() {
        when(repository.findById(any()))
                .thenAnswer(call -> Optional.ofNullable(rows.get(call.<UUID>getArgument(0))));
        when(repository.findActiveByFingerprint(any()))
                .thenAnswer(call -> rows.values().stream()
                        .filter(incident -> incident.getFingerprint().equals(call.getArgument(0)))
                        .filter(incident -> !incident.getStatus().isTerminal())
                        .findFirst());
        when(repository.saveAndFlush(any(Incident.class)))
                .thenAnswer(call -> save(call.getArgument(0)));
    }

    IncidentRepository repository() {
        return repository;
    }

    Incident save(Incident incident) {
        rows.put(incident.getId(), incident);
        return incident;
    }

    int size() {
        return rows.size();
    }
}
