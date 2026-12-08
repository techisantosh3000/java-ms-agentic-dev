package com.publicissapient.triage.remediation.persistence;

import com.publicissapient.triage.remediation.domain.RemediationPolicy;
import org.springframework.data.jpa.repository.JpaRepository;

/** The single policy row has id {@link RemediationPolicy#SINGLETON_ID}. */
public interface RemediationPolicyRepository extends JpaRepository<RemediationPolicy, Long> {
}
