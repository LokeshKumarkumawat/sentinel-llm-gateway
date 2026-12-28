package com.bytebyteboot.sentinel.auth;

import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class ApiKeyService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient db;

    /**
     * Saves a database trip on every call. A revoked key stops working within 30 seconds.
     */
    private final Cache<String, Optional<Caller>> cache = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofSeconds(30))
            .build();

    public ApiKeyService(JdbcClient db) {
        this.db = db;
    }

    public Caller authenticate(String authorizationHeader) {
        if (authorizationHeader != null && authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String hash = hash(authorizationHeader.substring(7).trim());
            // Do not use cache.get(key, loader) here: it holds a lock during the database call,
            // and on Java 21 that blocks the real thread under our virtual thread.
            Optional<Caller> caller = cache.getIfPresent(hash);
            if (caller == null) {
                caller = load(hash);
                cache.put(hash, caller);
            }
            if (caller.isPresent()) {
                return caller.get();
            }
        }
        throw new GatewayException(401, "invalid_api_key", "Missing, wrong or revoked Sentinel API key.");
    }

    private Optional<Caller> load(String hash) {
        return db.sql("""
                        SELECT t.id AS team_id, t.name AS team_name, t.monthly_token_limit AS team_limit,
                               t.redis_down_policy, a.id AS app_id, a.name AS app_name,
                               a.monthly_token_limit AS app_limit, a.requests_per_minute, a.burst,
                               a.mask_pii, a.injection_mode, a.cache_minutes
                        FROM api_key k
                        JOIN app a  ON a.id = k.app_id
                        JOIN team t ON t.id = a.team_id
                        WHERE k.key_hash = :hash AND k.revoked_at IS NULL
                        """)
                .param("hash", hash)
                .query((row, n) -> new Caller(
                        row.getLong("team_id"), row.getString("team_name"), row.getLong("team_limit"),
                        "OPEN".equals(row.getString("redis_down_policy")),
                        row.getLong("app_id"), row.getString("app_name"), row.getLong("app_limit"),
                        row.getInt("requests_per_minute"), row.getInt("burst"),
                        row.getBoolean("mask_pii"), row.getString("injection_mode"), row.getInt("cache_minutes")))
                .optional();
    }

    /**
     * 32 random bytes. Nobody can guess this, so a fast hash (SHA-256) is safe for storing it.
     */
    public static String newKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return "sk-sent-" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String hash(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);     // every JDK has SHA-256
        }
    }
}

