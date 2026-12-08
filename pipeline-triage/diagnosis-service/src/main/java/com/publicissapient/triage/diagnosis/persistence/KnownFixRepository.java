package com.publicissapient.triage.diagnosis.persistence;

import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.diagnosis.domain.KnownFix;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KnownFixRepository extends JpaRepository<KnownFix, String> {

    List<KnownFix> findAllByOrderByFingerprint();

    List<KnownFix> findByCategoryOrderByFingerprint(RootCauseCategory category);
}
