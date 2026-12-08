package com.publicissapient.triage.remediation.bdd;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.remediation.domain.RemediationAction;
import com.publicissapient.triage.remediation.persistence.RemediationActionRepository;
import com.publicissapient.triage.remediation.persistence.RemediationPolicyRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Map-backed fakes of the repository methods the remediation service uses. */
final class InMemoryRemediationRepositories {

    private final Map<UUID, RemediationAction> rows = new LinkedHashMap<>();

    RemediationActionRepository actions() {
        var repository = mock(RemediationActionRepository.class);
        when(repository.save(any(RemediationAction.class))).thenAnswer(call -> {
            RemediationAction action = call.getArgument(0);
            rows.put(action.getId(), action);
            return action;
        });
        when(repository.findById(any()))
                .thenAnswer(call -> Optional.ofNullable(rows.get(call.<UUID>getArgument(0))));
        when(repository.countByIncidentIdAndActionType(any(), any()))
                .thenAnswer(call -> rows.values().stream()
                        .filter(action -> action.getIncidentId().equals(call.getArgument(0)))
                        .filter(action -> action.getActionType() == call.getArgument(1))
                        .count());
        return repository;
    }

    /** Empty, so that the service applies the default policy. */
    RemediationPolicyRepository policies() {
        var repository = mock(RemediationPolicyRepository.class);
        when(repository.findById(any())).thenReturn(Optional.empty());
        return repository;
    }

    List<RemediationAction> storedActions() {
        return new ArrayList<>(rows.values());
    }
}
