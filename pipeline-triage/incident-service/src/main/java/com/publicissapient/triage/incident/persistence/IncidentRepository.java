package com.publicissapient.triage.incident.persistence;

import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.incident.domain.Incident;
import com.publicissapient.triage.incident.domain.IncidentStatus;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IncidentRepository extends JpaRepository<Incident, UUID> {

    /** The single non-terminal incident for a fingerprint, if any (guaranteed unique by a partial index). */
    @Query("""
            select i from Incident i
            where i.fingerprint = :fp
              and i.status in (
                com.publicissapient.triage.incident.domain.IncidentStatus.OPEN,
                com.publicissapient.triage.incident.domain.IncidentStatus.DIAGNOSED,
                com.publicissapient.triage.incident.domain.IncidentStatus.REMEDIATING)
            """)
    Optional<Incident> findActiveByFingerprint(@Param("fp") String fp);

    /** Filters by status and pipeline id; a {@code null} argument disables that filter. */
    @Query("""
            select i from Incident i
            where (:status is null or i.status = :status)
              and (:pipelineId is null or i.pipelineId = :pipelineId)
            """)
    Page<Incident> search(
            @Param("status") IncidentStatus status, @Param("pipelineId") String pipelineId, Pageable p);

    long countByStatusInAndSeverity(Collection<IncidentStatus> statuses, Severity severity);
}
