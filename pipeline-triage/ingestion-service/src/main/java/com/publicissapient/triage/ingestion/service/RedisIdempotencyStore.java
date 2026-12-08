package com.publicissapient.triage.ingestion.service;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis {@code SET NX} implementation. It fails open: when Redis cannot be used the webhook is treated as new,
 * because a duplicate event is preferable to a lost failure.
 */
@Component
public final class RedisIdempotencyStore implements IdempotencyStore {

    private static final Logger log = LoggerFactory.getLogger(RedisIdempotencyStore.class);

    private final StringRedisTemplate redis;

    public RedisIdempotencyStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public boolean firstSeen(String key, Duration ttl) {
        try {
            // Only an explicit "already present" marks a duplicate; a null reply does not.
            return !Boolean.FALSE.equals(redis.opsForValue()
                    .setIfAbsent(com.publicissapient.triage.common.security.TenantContext.scoped(key), "1", ttl));
        } catch (DataAccessException e) {
            // Includes RedisConnectionFailureException and command timeouts.
            log.warn("Idempotency check unavailable, accepting key={} cause={}", key, e.getMessage());
            return true;
        }
    }
}
