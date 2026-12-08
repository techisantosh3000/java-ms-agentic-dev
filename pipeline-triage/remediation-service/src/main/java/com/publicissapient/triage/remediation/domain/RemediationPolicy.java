package com.publicissapient.triage.remediation.domain;

import org.hibernate.annotations.TenantId;
import org.hibernate.annotations.PartitionKey;
import com.publicissapient.triage.common.event.RootCauseCategory;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** The auto-retry policy. There is exactly one, stored in the row with id {@value #SINGLETON_ID}. */
@Entity
@Table(name = "remediation_policy")
public class RemediationPolicy {

    @TenantId
    @PartitionKey
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private String tenantId;

    public static final long SINGLETON_ID = 1L;

    /** The only categories a retry can plausibly fix. */
    private static final Set<RootCauseCategory> RETRYABLE = Collections.unmodifiableSet(EnumSet.of(
            RootCauseCategory.TRANSIENT_INFRA,
            RootCauseCategory.UPSTREAM_DELAY,
            RootCauseCategory.RESOURCE_EXHAUSTION));

    private static final double LOWEST_MIN_CONFIDENCE = 0.5;
    private static final int HIGHEST_MAX_ATTEMPTS = 5;

    @Id
    private Long id;

    @Column(name = "auto_retry_categories", nullable = false)
    private String autoRetryCategories;

    @Column(name = "min_confidence", nullable = false)
    private double minConfidence;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "auto_retry_enabled", nullable = false)
    private boolean autoRetryEnabled;

    protected RemediationPolicy() {
        // required by JPA
    }

    public RemediationPolicy(Set<RootCauseCategory> autoRetryCategories, double minConfidence, int maxAttempts,
            boolean autoRetryEnabled) {
        this.id = SINGLETON_ID;
        update(autoRetryCategories, minConfidence, maxAttempts, autoRetryEnabled);
    }

    /** The policy a new installation starts with; the Flyway migration inserts the same values. */
    public static RemediationPolicy defaults() {
        return new RemediationPolicy(
                EnumSet.of(RootCauseCategory.TRANSIENT_INFRA, RootCauseCategory.UPSTREAM_DELAY), 0.80, 3, true);
    }

    /**
     * Replaces all settings. Nothing changes if any value is invalid.
     *
     * @throws IllegalArgumentException if a category cannot be auto-retried, {@code minConfidence} is outside
     *         [0.5,1] or {@code maxAttempts} is outside [1,5]
     */
    public void update(Set<RootCauseCategory> categories, double newMinConfidence, int newMaxAttempts,
            boolean enabled) {
        if (categories == null) {
            throw new IllegalArgumentException("autoRetryCategories is required");
        }
        for (var category : categories) {
            if (category == null || !RETRYABLE.contains(category)) {
                throw new IllegalArgumentException(
                        "Category cannot be auto-retried: " + category + "; allowed: " + RETRYABLE);
            }
        }
        // Written as a negated range check so that NaN is rejected too.
        if (!(newMinConfidence >= LOWEST_MIN_CONFIDENCE && newMinConfidence <= 1.0)) {
            throw new IllegalArgumentException("minConfidence must be within [0.5,1]: " + newMinConfidence);
        }
        if (newMaxAttempts < 1 || newMaxAttempts > HIGHEST_MAX_ATTEMPTS) {
            throw new IllegalArgumentException("maxAttempts must be within [1,5]: " + newMaxAttempts);
        }
        this.autoRetryCategories = categories.stream()
                .sorted()
                .map(Enum::name)
                .collect(Collectors.joining(","));
        this.minConfidence = newMinConfidence;
        this.maxAttempts = newMaxAttempts;
        this.autoRetryEnabled = enabled;
    }

    /**
     * Whether a failure may be retried without a human.
     *
     * @param attempt the number the retry would have, starting at 1
     */
    public boolean allowsAutoRetry(RootCauseCategory c, double confidence, int attempt) {
        Objects.requireNonNull(c, "category");
        return autoRetryEnabled
                && getAutoRetryCategories().contains(c)
                && confidence >= minConfidence
                && attempt <= maxAttempts;
    }

    public Long getId() {
        return id;
    }

    public Set<RootCauseCategory> getAutoRetryCategories() {
        return Arrays.stream(autoRetryCategories.split(","))
                .map(String::strip)
                .filter(name -> !name.isEmpty())
                .map(RootCauseCategory::valueOf)
                .collect(Collectors.collectingAndThen(
                        Collectors.toCollection(() -> EnumSet.noneOf(RootCauseCategory.class)),
                        Collections::unmodifiableSet));
    }

    public double getMinConfidence() {
        return minConfidence;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public boolean isAutoRetryEnabled() {
        return autoRetryEnabled;
    }
}
