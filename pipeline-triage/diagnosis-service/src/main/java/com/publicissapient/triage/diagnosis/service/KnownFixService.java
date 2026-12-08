package com.publicissapient.triage.diagnosis.service;

import com.publicissapient.triage.common.security.TenantContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.diagnosis.domain.KnownFix;
import com.publicissapient.triage.diagnosis.domain.KnownFixLookup;
import com.publicissapient.triage.diagnosis.domain.KnownFixView;
import com.publicissapient.triage.diagnosis.persistence.KnownFixRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The known-fix knowledge base: the database, with a Redis cache-aside in front of the lookup by fingerprint.
 * Redis is optional: when it fails, the database answers. Each lookup counts into
 * {@code triage.knownfix.cache} with {@code result=hit} or {@code result=miss}; a removed entry counts into
 * {@code triage.knownfix.cache.evictions}; a cache operation that failed and was skipped counts into
 * {@code triage.knownfix.cache.fallbacks} with {@code operation=read}, {@code write} or {@code evict}.
 */
@Service
public class KnownFixService implements KnownFixLookup {

    private static final Logger log = LoggerFactory.getLogger(KnownFixService.class);
    private static final String KEY_PREFIX = "dia:kb:";
    private static final Duration TTL = Duration.ofDays(7);
    private static final String CACHE_METRIC = "triage.knownfix.cache";
    private static final String EVICTION_METRIC = CACHE_METRIC + ".evictions";
    private static final String FALLBACK_METRIC = CACHE_METRIC + ".fallbacks";

    private final KnownFixRepository knownFixes;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    private final MeterRegistry meters;

    public KnownFixService(KnownFixRepository knownFixes, StringRedisTemplate redis, ObjectMapper objectMapper,
            MeterRegistry meters) {
        this.meters = meters;
        this.knownFixes = knownFixes;
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<KnownFixView> find(String fingerprint) {
        var cached = readCache(fingerprint);
        meters.counter(CACHE_METRIC, "result", cached.isPresent() ? "hit" : "miss").increment();
        if (cached.isPresent()) {
            return cached;
        }
        var stored = knownFixes.findById(fingerprint).map(KnownFix::toView);
        stored.ifPresent(view -> writeCache(fingerprint, view));
        return stored;
    }

    /** Known fixes ordered by fingerprint; a {@code null} category disables the filter. */
    @Transactional(readOnly = true)
    public List<KnownFix> list(RootCauseCategory category) {
        return category == null
                ? knownFixes.findAllByOrderByFingerprint()
                : knownFixes.findByCategoryOrderByFingerprint(category);
    }

    /** Creates or replaces the fix for a fingerprint and evicts the cached copy. */
    @Transactional
    public KnownFix upsert(String fingerprint, RootCauseCategory category, String fix) {
        var existing = knownFixes.findById(fingerprint);
        existing.ifPresent(known -> known.update(category, fix));
        var saved = knownFixes.save(existing.orElseGet(() -> new KnownFix(fingerprint, category, fix)));
        evictAfterCommit(fingerprint);
        return saved;
    }

    /** Stores the resolution as a known fix when the resolver asked for it and there is something to store. */
    @Transactional
    public void learnFrom(IncidentResolvedEvent e) {
        if (!e.saveAsKnownFix() || e.category() == null) {
            return;
        }
        if (e.resolution() == null || e.resolution().isBlank()) {
            log.warn("No resolution text to learn from for incident {}", e.incidentId());
            return;
        }
        upsert(e.fingerprint(), e.category(), e.resolution());
        log.info("Learned a known fix from incident {}", e.incidentId());
    }

    /** Counts a diagnosis that was answered by the known fix of this fingerprint. */
    @Transactional
    public void recordApplication(String fingerprint) {
        knownFixes.findById(fingerprint).ifPresent(KnownFix::applied);
    }

    private Optional<KnownFixView> readCache(String fingerprint) {
        try {
            var json = redis.opsForValue().get(KEY_PREFIX + TenantContext.scoped(fingerprint));
            if (json == null) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(json, KnownFixView.class));
        } catch (DataAccessException ex) {
            fellBack("read");
            log.warn("Known-fix cache read failed, using the database: {}", ex.getClass().getSimpleName());
            return Optional.empty();
        } catch (JsonProcessingException ex) {
            fellBack("read");
            // The database answer overwrites the unreadable entry.
            log.warn("Ignoring an unreadable known-fix cache entry for fingerprint={}", fingerprint);
            return Optional.empty();
        }
    }

    private void writeCache(String fingerprint, KnownFixView view) {
        try {
            redis.opsForValue().set(
                    KEY_PREFIX + TenantContext.scoped(fingerprint), objectMapper.writeValueAsString(view), TTL);
        } catch (DataAccessException | JsonProcessingException ex) {
            fellBack("write");
            log.warn("Known-fix cache write failed: {}", ex.getClass().getSimpleName());
        }
    }

    /** Evicting before the commit would let a concurrent reader cache the old row again. */
    private void evictAfterCommit(String fingerprint) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            evict(fingerprint);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                evict(fingerprint);
            }
        });
    }

    private void evict(String fingerprint) {
        try {
            if (Boolean.TRUE.equals(redis.delete(KEY_PREFIX + TenantContext.scoped(fingerprint)))) {
                meters.counter(EVICTION_METRIC).increment();
            }
        } catch (DataAccessException ex) {
            fellBack("evict");
            log.warn("Known-fix cache eviction failed for fingerprint={}; a stale entry may be served until it "
                    + "expires: {}", fingerprint, ex.getClass().getSimpleName());
        }
    }

    private void fellBack(String operation) {
        meters.counter(FALLBACK_METRIC, "operation", operation).increment();
    }
}
