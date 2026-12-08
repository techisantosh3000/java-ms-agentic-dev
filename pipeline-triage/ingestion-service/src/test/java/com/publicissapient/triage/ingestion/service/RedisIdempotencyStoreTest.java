package com.publicissapient.triage.ingestion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class RedisIdempotencyStoreTest {

    private static final Duration TTL = Duration.ofHours(24);

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> values;

    @Test
    void keyThatWasAbsentIsFirstSeen() {
        redisReplies(Boolean.TRUE);

        assertThat(new RedisIdempotencyStore(redis).firstSeen("k", TTL)).isTrue();
    }

    @Test
    void keyThatWasPresentIsNotFirstSeen() {
        redisReplies(Boolean.FALSE);

        assertThat(new RedisIdempotencyStore(redis).firstSeen("k", TTL)).isFalse();
    }

    @Test
    void missingReplyFailsOpen() {
        redisReplies(null);

        assertThat(new RedisIdempotencyStore(redis).firstSeen("k", TTL)).isTrue();
    }

    @Test
    void connectionFailureFailsOpen() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent("k", "1", TTL)).thenThrow(new RedisConnectionFailureException("down"));

        assertThat(new RedisIdempotencyStore(redis).firstSeen("k", TTL)).isTrue();
    }

    @Test
    void commandTimeoutFailsOpen() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent("k", "1", TTL)).thenThrow(new QueryTimeoutException("slow"));

        assertThat(new RedisIdempotencyStore(redis).firstSeen("k", TTL)).isTrue();
    }

    private void redisReplies(Boolean reply) {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent("k", "1", TTL)).thenReturn(reply);
    }
}
