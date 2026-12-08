package com.publicissapient.triage.diagnosis.domain;

import org.hibernate.annotations.TenantId;
import org.hibernate.annotations.PartitionKey;
import com.publicissapient.triage.common.event.RootCauseCategory;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A fix that is known to work for every failure with the same fingerprint. */
@Entity
@Table(name = "known_fix")
public class KnownFix {

    @TenantId
    @PartitionKey
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private String tenantId;

    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 64)
    private String fingerprint;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 64)
    private RootCauseCategory category;

    @Column(nullable = false, columnDefinition = "text")
    private String fix;

    @Column(name = "times_applied", nullable = false)
    private int timesApplied;

    @Column(name = "last_applied_at")
    private Instant lastAppliedAt;

    protected KnownFix() {
        // required by JPA
    }

    public KnownFix(String fingerprint, RootCauseCategory category, String fix) {
        this.fingerprint = Objects.requireNonNull(fingerprint, "fingerprint");
        update(category, fix);
    }

    /** Replaces the fix; the usage statistics are kept. */
    public void update(RootCauseCategory category, String fix) {
        this.category = Objects.requireNonNull(category, "category");
        this.fix = Objects.requireNonNull(fix, "fix");
    }

    /** Counts one use of this fix in a diagnosis. */
    public void applied() {
        timesApplied++;
        lastAppliedAt = Instant.now();
    }

    public KnownFixView toView() {
        return new KnownFixView(category, fix);
    }

    public String getFingerprint() {
        return fingerprint;
    }

    public RootCauseCategory getCategory() {
        return category;
    }

    public String getFix() {
        return fix;
    }

    public int getTimesApplied() {
        return timesApplied;
    }

    public Instant getLastAppliedAt() {
        return lastAppliedAt;
    }
}
