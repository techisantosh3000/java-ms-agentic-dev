package com.publicissapient.triage.remediation.persistence;

import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.remediation.domain.RemediationAction;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RemediationActionRepository extends JpaRepository<RemediationAction, UUID> {

    long countByIncidentIdAndActionType(UUID incidentId, ActionType actionType);

    List<RemediationAction> findByStatus(ActionStatus status);

    List<RemediationAction> findByIncidentId(UUID incidentId);
}
