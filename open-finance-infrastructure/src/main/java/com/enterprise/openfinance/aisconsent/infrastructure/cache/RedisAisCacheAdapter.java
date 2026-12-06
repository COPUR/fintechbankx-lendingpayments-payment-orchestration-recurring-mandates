package com.enterprise.openfinance.aisconsent.infrastructure.cache;

import com.enterprise.openfinance.aisconsent.domain.model.AisAccount;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisCachePort;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Revocation-fenced Redis AIS cache adapter.
 * Stores consented accounts at {@code ais:accounts:{consentId}} and a revocation fence
 * at {@code ais:revoked:{consentId}} so concurrent reads can never repopulate stale data.
 */
@Component
public class RedisAisCacheAdapter implements AisCachePort {

    private static final TypeReference<List<AisAccount>> ACCOUNT_LIST = new TypeReference<>() {};
    private static final DefaultRedisScript<Long> FENCED_SET_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[2]) == 1 then return 0 end "
                    + "redis.call('SET', KEYS[1], ARGV[1], 'EX', tonumber(ARGV[2])) "
                    + "redis.call('SADD', KEYS[3], KEYS[1]) "
                    + "redis.call('EXPIRE', KEYS[3], tonumber(ARGV[2]) + 60) "
                    + "return 1",
            Long.class
    );

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisAisCacheAdapter(ObjectProvider<StringRedisTemplate> redisProvider, ObjectMapper objectMapper) {
        this.redisTemplate = redisProvider.getIfAvailable();
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<List<AisAccount>> getAccounts(String consentId, Instant now) {
        if (redisTemplate == null) {
            return Optional.empty();
        }
        try {
            if (isRevoked(consentId)) {
                return Optional.empty();
            }
            String raw = redisTemplate.opsForValue().get(accountsKey(consentId));
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(raw, ACCOUNT_LIST));
        } catch (DataAccessException | IOException ex) {
            return Optional.empty();
        }
    }

    @Override
    public void putAccounts(String consentId, List<AisAccount> accounts, Duration ttl) {
        if (redisTemplate == null || ttl == null || ttl.isZero() || ttl.isNegative()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(accounts);
            long ttlSeconds = Math.max(1L, ttl.toSeconds());
            redisTemplate.execute(
                    FENCED_SET_SCRIPT,
                    List.of(accountsKey(consentId), revokedKey(consentId), keysIndexKey(consentId)),
                    json,
                    String.valueOf(ttlSeconds)
            );
        } catch (DataAccessException | IOException ignored) {
            // Read cache failures fail open to PostgreSQL while DB consent gate always enforces status.
        }
    }

    @Override
    public boolean isRevoked(String consentId) {
        if (redisTemplate == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(revokedKey(consentId)));
        } catch (DataAccessException ex) {
            return false;
        }
    }

    @Override
    public void evictAndMarkRevoked(String consentId, Duration revocationFenceTtl) {
        if (redisTemplate == null) {
            return;
        }
        try {
            Duration ttl = (revocationFenceTtl == null || revocationFenceTtl.isNegative() || revocationFenceTtl.isZero())
                    ? Duration.ofMinutes(6)
                    : revocationFenceTtl;
            redisTemplate.opsForValue().set(revokedKey(consentId), "1", ttl);
            Set<String> keysToDelete = new HashSet<>();
            keysToDelete.add(accountsKey(consentId));
            Set<String> indexed = redisTemplate.opsForSet().members(keysIndexKey(consentId));
            if (indexed != null) {
                keysToDelete.addAll(indexed);
            }
            keysToDelete.add(keysIndexKey(consentId));
            redisTemplate.delete(keysToDelete);
        } catch (DataAccessException ignored) {
            // PostgreSQL REVOKED state enforces authoritative refusal if Redis is unavailable.
        }
    }

    public static String accountsKey(String consentId) {
        return "ais:accounts:" + consentId;
    }

    public static String revokedKey(String consentId) {
        return "ais:revoked:" + consentId;
    }

    public static String keysIndexKey(String consentId) {
        return "ais:keys:" + consentId;
    }
}
