package com.bytebyteboot.sentinel.admin;

import com.bytebyteboot.sentinel.auth.ApiKeyService;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin")
public class AdminController {

    public record NewTeam(String name, long monthlyTokenLimit, String redisDownPolicy) {}

    public record NewApp(String name, long monthlyTokenLimit, int requestsPerMinute, int burst) {}

    /** How Sentinel protects one app. */
    public record Policy(boolean maskPii, String injectionMode, int cacheMinutes) {}

    private final JdbcClient db;
    private final AdminAuth auth;

    public AdminController(JdbcClient db, AdminAuth auth) {
        this.db = db;
        this.auth = auth;
    }

    @PostMapping("/teams")
    public Map<String, Object> createTeam(@RequestHeader(name = "X-Admin-Token", required = false) String token,
                                          @RequestBody NewTeam team) {
        auth.check(token);
        long id = db.sql("""
                        INSERT INTO team (name, monthly_token_limit, redis_down_policy)
                        VALUES (:name, :limit, :policy) RETURNING id
                        """)
                .param("name", team.name())
                .param("limit", team.monthlyTokenLimit())
                .param("policy", team.redisDownPolicy() == null ? "CLOSED" : team.redisDownPolicy())
                .query(Long.class).single();
        return Map.of("teamId", id);
    }

    @PostMapping("/teams/{teamId}/apps")
    public Map<String, Object> createApp(@RequestHeader(name = "X-Admin-Token", required = false) String token,
                                         @PathVariable("teamId") long teamId, @RequestBody NewApp app) {
        auth.check(token);
        long id = db.sql("""
                        INSERT INTO app (team_id, name, monthly_token_limit, requests_per_minute, burst)
                        VALUES (:team, :name, :limit, :rpm, :burst) RETURNING id
                        """)
                .param("team", teamId)
                .param("name", app.name())
                .param("limit", app.monthlyTokenLimit())
                .param("rpm", app.requestsPerMinute())
                .param("burst", app.burst())
                .query(Long.class).single();
        return Map.of("appId", id);
    }

    /** The full key is shown only here, only once. We keep just its hash. */
    @PostMapping("/apps/{appId}/keys")
    public Map<String, Object> createKey(@RequestHeader(name = "X-Admin-Token", required = false) String token,
                                         @PathVariable("appId") long appId) {
        auth.check(token);
        String key = ApiKeyService.newKey();
        long id = db.sql("INSERT INTO api_key (app_id, key_prefix, key_hash) VALUES (:app, :prefix, :hash) RETURNING id")
                .param("app", appId)
                .param("prefix", key.substring(0, 14))
                .param("hash", ApiKeyService.hash(key))
                .query(Long.class).single();
        return Map.of("keyId", id, "key", key);
    }

    @DeleteMapping("/keys/{keyId}")
    public Map<String, Object> revokeKey(@RequestHeader(name = "X-Admin-Token", required = false) String token,
                                         @PathVariable("keyId") long keyId) {
        auth.check(token);
        int changed = db.sql("UPDATE api_key SET revoked_at = now() WHERE id = :id AND revoked_at IS NULL")
                .param("id", keyId).update();
        return Map.of("revoked", changed == 1);
    }

    /** Changes the protection of one app. Works for new calls after at most 30 seconds. */
    @PutMapping("/apps/{appId}/policy")
    public Map<String, Object> setPolicy(@RequestHeader(name = "X-Admin-Token", required = false) String token,
                                         @PathVariable("appId") long appId, @RequestBody Policy policy) {
        auth.check(token);
        int changed = db.sql("""
                        UPDATE app SET mask_pii = :mask, injection_mode = :injection, cache_minutes = :cache
                        WHERE id = :app
                        """)
                .param("mask", policy.maskPii())
                .param("injection", policy.injectionMode())
                .param("cache", policy.cacheMinutes())
                .param("app", appId)
                .update();
        return Map.of("changed", changed == 1);
    }
}