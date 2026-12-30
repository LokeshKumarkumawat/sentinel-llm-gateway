package com.bytebyteboot.sentinel.admission;

import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.auth.Caller;
import com.bytebyteboot.sentinel.config.SentinelProperties;
import com.bytebyteboot.sentinel.usage.BudgetAlert;
import com.bytebyteboot.sentinel.usage.UsagePublisher;
import com.bytebyteboot.sentinel.provider.Breakers;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

/** The gate: may this call go to the provider? All pods share the counters in Redis. */
@Service
public class AdmissionService {

    private static final Logger log = LoggerFactory.getLogger(AdmissionService.class);
    private static final String KEEP_MONTH = String.valueOf(Duration.ofDays(40).toSeconds());
    private static final String KEEP_RESERVATION = String.valueOf(Duration.ofHours(1).toSeconds());

    @SuppressWarnings("rawtypes")
    private final RedisScript<List> admitScript = RedisScript.of(new ClassPathResource("redis/admit.lua"), List.class);
    @SuppressWarnings("rawtypes")
    private final RedisScript<List> settleScript = RedisScript.of(new ClassPathResource("redis/settle.lua"), List.class);

    private final StringRedisTemplate redis;
    private final UsagePublisher publisher;
    private final int pods;
    private final CircuitBreaker redisBreaker;
    private final LocalLimiter localLimiter = new LocalLimiter(System::currentTimeMillis);

    public AdmissionService(StringRedisTemplate redis, UsagePublisher publisher, SentinelProperties config,
                            Breakers breakers) {
        this.redis = redis;
        this.publisher = publisher;
        this.pods = Math.max(1, config.expectedPods());
        this.redisBreaker = breakers.of("redis");
    }

    public Reservation admit(Caller caller, UUID requestId, long tokens) {
        String month = YearMonth.now(ZoneOffset.UTC).toString();          // for example 2026-12
        // {t7} is a Redis "hash tag": in a Redis Cluster all keys of one team stay on one server,
        // and a script can only use keys that are on the same server.
        String team = "sentinel:{t" + caller.teamId() + "}:";
        String app = team + "a" + caller.appId() + ":";
        String teamUsed = team + "used:" + month;
        String appUsed = app + "used:" + month;
        String reservation = app + "hold:" + requestId;          // BudgetRepair reads the team and the app from this name

        List<?> answer;
        try {
            // When Redis is known to be down, the breaker says no at once. Nobody waits 250 ms for nothing.
            answer = redisBreaker.executeSupplier(() ->
                    redis.execute(admitScript, List.of(app + "rate", teamUsed, appUsed, reservation),
                            String.valueOf(caller.requestsPerMinute()), String.valueOf(caller.burst()),
                            String.valueOf(caller.teamTokenLimit()), String.valueOf(caller.appTokenLimit()),
                            String.valueOf(tokens), KEEP_MONTH, KEEP_RESERVATION));
        } catch (DataAccessException | CallNotPermittedException e) {
            return admitWithoutRedis(caller, month, e);
        }

        long code = number(answer, 0);
        long value = number(answer, 1);
        if (code == 2) {
            throw new GatewayException(429, "rate_limited",
                    "App '" + caller.appName() + "' sends too many requests.", Math.max(1, (value + 999) / 1000));
        }
        if (code == 3 || code == 4) {
            String who = code == 3 ? "Team '" + caller.teamName() + "'" : "App '" + caller.appName() + "'";
            // 402, not 429: OpenAI SDKs retry a 429 by themselves, and a retry cannot fix an empty budget.
            throw new GatewayException(402, "budget_exceeded", who + " has " + value
                    + " tokens left this month, and this call needs up to " + tokens + ".");
        }
        return new Reservation(caller, month, true, List.of(reservation, teamUsed, appUsed,
                team + "alert:" + month, app + "alert:" + month));
    }

    private Reservation admitWithoutRedis(Caller caller, String month, RuntimeException e) {
        log.error("REDIS DOWN: team={} policy={} cause={}", caller.teamName(),
                caller.allowWhenRedisIsDown() ? "OPEN" : "CLOSED", e.getMessage());
        if (!caller.allowWhenRedisIsDown()) {
            throw new GatewayException(503, "limiter_unavailable", "Budgets cannot be checked right now.", 5);
        }
        long waitMs = localLimiter.tryTake(caller.appId(),
                Math.max(1.0, (double) caller.requestsPerMinute() / pods),
                Math.max(1.0, (double) caller.burst() / pods));
        if (waitMs > 0) {
            throw new GatewayException(429, "rate_limited",
                    "App '" + caller.appName() + "' sends too many requests.", (waitMs + 999) / 1000);
        }
        return new Reservation(caller, month, false, List.of());
    }

    /** Replaces the reserved tokens with the real number. Safe to call twice. Never throws. */
    public void settle(Reservation reservation, long realTokens) {
        if (!reservation.held()) {
            return;
        }
        Caller caller = reservation.caller();
        try {
            List<?> answer = redisBreaker.executeSupplier(() ->
                    redis.execute(settleScript, reservation.settleKeys(), String.valueOf(realTokens),
                            String.valueOf(caller.teamTokenLimit()), String.valueOf(caller.appTokenLimit()), KEEP_MONTH));
            if (number(answer, 3) == 1) {
                publisher.publish(new BudgetAlert("TEAM", caller.teamId(), reservation.month(),
                        number(answer, 1), caller.teamTokenLimit()));
            }
            if (number(answer, 4) == 1) {
                publisher.publish(new BudgetAlert("APP", caller.appId(), reservation.month(),
                        number(answer, 2), caller.appTokenLimit()));
            }
        } catch (DataAccessException | CallNotPermittedException e) {
            log.error("Could not settle a reservation for team={}. The counter is now a little too high.",
                    caller.teamName(), e);
        }
    }

    private static long number(List<?> answer, int index) {
        return ((Number) answer.get(index)).longValue();
    }
}