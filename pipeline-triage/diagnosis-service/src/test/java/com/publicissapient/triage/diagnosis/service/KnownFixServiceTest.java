package com.publicissapient.triage.diagnosis.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.diagnosis.domain.KnownFix;
import com.publicissapient.triage.diagnosis.domain.KnownFixView;
import com.publicissapient.triage.diagnosis.persistence.KnownFixRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class KnownFixServiceTest {

    private static final String FINGERPRINT = "a".repeat(64);
    private static final String KEY = "dia:kb:" + FINGERPRINT;
    private static final Duration TTL = Duration.ofDays(7);
    private static final String JSON = """
            {"category":"SCHEMA_DRIFT","fix":"Refresh the schema"}""";
    private static final KnownFixView VIEW =
            new KnownFixView(RootCauseCategory.SCHEMA_DRIFT, "Refresh the schema");

    @Mock
    private KnownFixRepository repository;

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> values;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private KnownFixService service;

    @BeforeEach
    void setUp() {
        service = new KnownFixService(repository, redis, new ObjectMapper(), meters);
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void cacheHitDoesNotReadTheDatabase() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(KEY)).thenReturn(JSON);

        assertThat(service.find(FINGERPRINT)).contains(VIEW);

        verifyNoInteractions(repository);
        assertThat(lookups("hit")).isEqualTo(1);
    }

    @Test
    void cacheMissReadsTheDatabaseAndCachesTheFixForSevenDays() {
        when(redis.opsForValue()).thenReturn(values);
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.of(storedFix()));

        assertThat(service.find(FINGERPRINT)).contains(VIEW);

        verify(values).set(KEY, JSON, TTL);
        assertThat(lookups("miss")).isEqualTo(1);
    }

    @Test
    void afterAnUpsertTheNextLookupReadsTheDatabaseAgain() {
        var entries = new HashMap<String, String>();
        entries.put(KEY, JSON);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(KEY)).thenAnswer(call -> entries.get(KEY));
        when(redis.delete(KEY)).thenAnswer(call -> entries.remove(KEY) != null);
        var stored = storedFix();
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.of(stored));
        when(repository.save(stored)).thenReturn(stored);
        assertThat(service.find(FINGERPRINT)).contains(VIEW);

        service.upsert(FINGERPRINT, RootCauseCategory.CODE_DEFECT, "Patch the job");

        assertThat(service.find(FINGERPRINT))
                .contains(new KnownFixView(RootCauseCategory.CODE_DEFECT, "Patch the job"));
        assertThat(lookups("hit")).isEqualTo(1);
        assertThat(lookups("miss")).isEqualTo(1);
        assertThat(evictions()).isEqualTo(1);
    }

    @Test
    void invalidatingAnAbsentEntryCountsNoEviction() {
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.empty());
        when(redis.delete(KEY)).thenReturn(false);

        service.upsert(FINGERPRINT, RootCauseCategory.CODE_DEFECT, "Patch the job");

        assertThat(evictions()).isZero();
    }

    @Test
    void failingCacheWriteStillAnswersFromTheDatabase() {
        when(redis.opsForValue()).thenReturn(values);
        doThrow(new RedisConnectionFailureException("down")).when(values).set(KEY, JSON, TTL);
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.of(storedFix()));

        assertThat(service.find(FINGERPRINT)).contains(VIEW);

        assertThat(fallbacks("write")).isEqualTo(1);
        assertThat(fallbacks("read")).isZero();
    }

    @Test
    void unknownFingerprintIsNotCached() {
        when(redis.opsForValue()).thenReturn(values);
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.empty());

        assertThat(service.find(FINGERPRINT)).isEmpty();

        verify(values, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void redisFailureFallsBackToTheDatabase() {
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.of(storedFix()));

        assertThat(service.find(FINGERPRINT)).contains(VIEW);

        assertThat(lookups("miss")).isEqualTo(1);
        assertThat(fallbacks("read")).isEqualTo(1);
        assertThat(fallbacks("write")).isEqualTo(1);
    }

    @Test
    void unreadableCacheEntryIsReplacedFromTheDatabase() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(KEY)).thenReturn("not json");
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.of(storedFix()));

        assertThat(service.find(FINGERPRINT)).contains(VIEW);

        verify(values).set(KEY, JSON, TTL);
        assertThat(fallbacks("read")).isEqualTo(1);
    }

    @Test
    void upsertCreatesAMissingFixAndEvictsTheCache() {
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.empty());
        when(repository.save(any(KnownFix.class))).thenAnswer(call -> call.getArgument(0));

        var saved = service.upsert(FINGERPRINT, RootCauseCategory.CODE_DEFECT, "Patch the job");

        assertThat(saved.getFingerprint()).isEqualTo(FINGERPRINT);
        assertThat(saved.getCategory()).isEqualTo(RootCauseCategory.CODE_DEFECT);
        assertThat(saved.getFix()).isEqualTo("Patch the job");
        verify(redis).delete(KEY);
    }

    @Test
    void upsertUpdatesAnExistingFixAndKeepsItsStatistics() {
        var existing = storedFix();
        existing.applied();
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.of(existing));
        when(repository.save(existing)).thenReturn(existing);

        var saved = service.upsert(FINGERPRINT, RootCauseCategory.CODE_DEFECT, "Patch the job");

        assertThat(saved.getFix()).isEqualTo("Patch the job");
        assertThat(saved.getTimesApplied()).isEqualTo(1);
    }

    @Test
    void upsertInATransactionEvictsOnlyAfterTheCommit() {
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.empty());
        TransactionSynchronizationManager.initSynchronization();

        service.upsert(FINGERPRINT, RootCauseCategory.CODE_DEFECT, "Patch the job");

        verifyNoInteractions(redis);
        List.copyOf(TransactionSynchronizationManager.getSynchronizations())
                .forEach(TransactionSynchronization::afterCommit);
        verify(redis).delete(KEY);
    }

    @Test
    void upsertSucceedsWhenTheCacheCannotBeEvicted() {
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.empty());
        when(repository.save(any(KnownFix.class))).thenAnswer(call -> call.getArgument(0));
        when(redis.delete(KEY)).thenThrow(new RedisConnectionFailureException("down"));

        var saved = service.upsert(FINGERPRINT, RootCauseCategory.CODE_DEFECT, "Patch the job");

        assertThat(saved.getFix()).isEqualTo("Patch the job");
        assertThat(fallbacks("evict")).isEqualTo(1);
        assertThat(evictions()).isZero();
    }

    @Test
    void learnsFromAResolutionMarkedAsKnownFix() {
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.empty());

        service.learnFrom(resolved(RootCauseCategory.DATA_QUALITY, "Deduplicate the input", true));

        var saved = ArgumentCaptor.forClass(KnownFix.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getCategory()).isEqualTo(RootCauseCategory.DATA_QUALITY);
        assertThat(saved.getValue().getFix()).isEqualTo("Deduplicate the input");
    }

    @Test
    void doesNotLearnWhenNotAskedTo() {
        service.learnFrom(resolved(RootCauseCategory.DATA_QUALITY, "Deduplicate the input", false));

        verifyNoInteractions(repository, redis);
    }

    @Test
    void doesNotLearnWithoutACategory() {
        service.learnFrom(resolved(null, "Deduplicate the input", true));

        verifyNoInteractions(repository, redis);
    }

    @Test
    void doesNotLearnWithoutAResolutionText() {
        service.learnFrom(resolved(RootCauseCategory.DATA_QUALITY, " ", true));

        verifyNoInteractions(repository, redis);
    }

    @Test
    void recordingAnApplicationCountsIt() {
        var existing = storedFix();
        when(repository.findById(FINGERPRINT)).thenReturn(Optional.of(existing));

        service.recordApplication(FINGERPRINT);

        assertThat(existing.getTimesApplied()).isEqualTo(1);
        assertThat(existing.getLastAppliedAt()).isNotNull();
    }

    @Test
    void listFiltersByCategoryOnlyWhenOneIsGiven() {
        var fix = storedFix();
        when(repository.findAllByOrderByFingerprint()).thenReturn(List.of(fix));
        when(repository.findByCategoryOrderByFingerprint(RootCauseCategory.CODE_DEFECT)).thenReturn(List.of());

        assertThat(service.list(null)).containsExactly(fix);
        assertThat(service.list(RootCauseCategory.CODE_DEFECT)).isEmpty();
    }

    private double lookups(String result) {
        return meters.counter("triage.knownfix.cache", "result", result).count();
    }

    private double evictions() {
        return meters.counter("triage.knownfix.cache.evictions").count();
    }

    private double fallbacks(String operation) {
        return meters.counter("triage.knownfix.cache.fallbacks", "operation", operation).count();
    }

    private static KnownFix storedFix() {
        return new KnownFix(FINGERPRINT, VIEW.category(), VIEW.fix());
    }

    private static IncidentResolvedEvent resolved(
            RootCauseCategory category, String resolution, boolean saveAsKnownFix) {
        return IncidentResolvedEvent.of(UUID.randomUUID(), FINGERPRINT, category, resolution, "engineer",
                saveAsKnownFix, "corr-1", "incident-service");
    }
}
