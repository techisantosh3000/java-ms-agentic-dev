package com.publicissapient.triage.diagnosis.persistence;

import com.publicissapient.triage.diagnosis.domain.Diagnosis;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DiagnosisRepository extends JpaRepository<Diagnosis, UUID> {

    Optional<Diagnosis> findByIncidentId(UUID incidentId);

    boolean existsByIncidentId(UUID incidentId);
}
