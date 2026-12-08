package com.publicissapient.triage.diagnosis.bdd;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.diagnosis.domain.Diagnosis;
import com.publicissapient.triage.diagnosis.domain.KnownFix;
import com.publicissapient.triage.diagnosis.persistence.DiagnosisRepository;
import com.publicissapient.triage.diagnosis.persistence.KnownFixRepository;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** Map-backed fakes of the database repositories and the Redis cache the diagnosis services use. */
final class InMemoryStores {

    private final Map<UUID, Diagnosis> diagnosisRows = new HashMap<>();
    private final Map<String, KnownFix> knownFixRows = new HashMap<>();
    private final Map<String, String> cacheEntries = new HashMap<>();

    DiagnosisRepository diagnoses() {
        var repository = mock(DiagnosisRepository.class);
        when(repository.existsByIncidentId(any()))
                .thenAnswer(call -> diagnosisRows.containsKey(call.<UUID>getArgument(0)));
        when(repository.findByIncidentId(any()))
                .thenAnswer(call -> Optional.ofNullable(diagnosisRows.get(call.<UUID>getArgument(0))));
        when(repository.saveAndFlush(any(Diagnosis.class))).thenAnswer(call -> {
            Diagnosis diagnosis = call.getArgument(0);
            diagnosisRows.put(diagnosis.getIncidentId(), diagnosis);
            return diagnosis;
        });
        return repository;
    }

    KnownFixRepository knownFixes() {
        var repository = mock(KnownFixRepository.class);
        when(repository.findById(anyString()))
                .thenAnswer(call -> Optional.ofNullable(knownFixRows.get(call.<String>getArgument(0))));
        when(repository.save(any(KnownFix.class))).thenAnswer(call -> {
            KnownFix fix = call.getArgument(0);
            knownFixRows.put(fix.getFingerprint(), fix);
            return fix;
        });
        return repository;
    }

    StringRedisTemplate redis() {
        var redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> cacheEntries.get(call.<String>getArgument(0)));
        doAnswer(call -> {
            cacheEntries.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(values).set(anyString(), anyString(), any(Duration.class));
        when(redis.delete(anyString()))
                .thenAnswer(call -> cacheEntries.remove(call.<String>getArgument(0)) != null);
        return redis;
    }
}
