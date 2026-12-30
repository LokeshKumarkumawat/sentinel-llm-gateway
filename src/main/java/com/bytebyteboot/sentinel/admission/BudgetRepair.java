package com.bytebyteboot.sentinel.admission;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Brings the budget counters in Redis back to the truth in PostgreSQL. They drift apart when a pod dies
 * during a call, or when Redis loses its data. Runs only in the worker, so only one copy works.
 */
@Component
@ConditionalOnProperty(name = "sentinel.worker.enabled", havingValue = "true", matchIfMissing = true)
public class BudgetRepair {

    private static final Logger log = LoggerFactory.getLogger(BudgetRepair.class);
    private static final Pattern HOLD = Pattern.compile("(sentinel:\\{t\\d+}:)(a\\d+:)hold:.+");

    private final StringRedisTemplate redis;
    private final JdbcClient db;

    public BudgetRepair(StringRedisTemplate redis, JdbcClient db) {
        this.redis = redis;
        this.db = db;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 60, timeUnit = TimeUnit.MINUTES)
    public void repair() {
        try {
            repair(Duration.ofSeconds(10));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Compares both sides at one moment in the past. At that moment a counter must be the tokens of all finished calls
     * plus the reserved tokens of all running calls. Then it waits, so that late bills can reach the database.
     * Returns the number of corrected counters.
     */
    int repair(Duration waitForLateBills) throws InterruptedException {
        String month = YearMonth.now(ZoneOffset.UTC).toString();
        OffsetDateTime monthStart = YearMonth.now(ZoneOffset.UTC).atDay(1).atStartOfDay().atOffset(ZoneOffset.UTC);
        record App(long team, long id) {}
        List<App> apps = db.sql("SELECT team_id, id FROM app").query((r, n) -> new App(r.getLong(1), r.getLong(2))).list();
        Set<String> keys = new TreeSet<>();
        for (App app : apps) {
            keys.add(teamKey(app.team(), month));
            keys.add(appKey(app.team(), app.id(), month));
        }

        OffsetDateTime moment = OffsetDateTime.now(ZoneOffset.UTC);
        Map<String, Long> isNow = new HashMap<>();
        for (String key : keys) {
            String value = redis.opsForValue().get(key);
            isNow.put(key, value == null ? 0 : Long.parseLong(value));
        }
        Map<String, Long> shouldBe = reservedTokens(month);
        Thread.sleep(waitForLateBills.toMillis());

        record Used(long team, long app, long tokens) {}
        db.sql("""
                        SELECT team_id, app_id, sum(input_tokens + output_tokens) AS tokens
                        FROM usage_event
                        WHERE occurred_at >= :start AND occurred_at + latency_ms * interval '1 millisecond' <= :moment
                        GROUP BY team_id, app_id
                        """)
                .param("start", monthStart)
                .param("moment", moment)
                .query((r, n) -> new Used(r.getLong("team_id"), r.getLong("app_id"), r.getLong("tokens")))
                .list()
                .forEach(used -> {
                    shouldBe.merge(teamKey(used.team(), month), used.tokens(), Long::sum);
                    shouldBe.merge(appKey(used.team(), used.app(), month), used.tokens(), Long::sum);
                });

        int repaired = 0;
        for (String key : keys) {
            long is = isNow.get(key);
            long fix = shouldBe.getOrDefault(key, 0L) - is;
            // We cannot read all keys in the same instant, so a busy team always looks a little wrong. Leave that alone.
            if (Math.abs(fix) >= Math.max(500, is / 100)) {
                redis.opsForValue().increment(key, fix);          // add, do not set: calls keep running meanwhile
                redis.expire(key, Duration.ofDays(40));
                log.warn("Budget counter {} corrected by {} tokens", key, fix);
                repaired++;
            }
        }
        return repaired;
    }

    /** A dead pod never settles its reservation. After one hour the reservation is gone, and the counter is too high. */
    private Map<String, Long> reservedTokens(String month) {
        Map<String, Long> reserved = new HashMap<>();
        try (Cursor<String> found = redis.scan(ScanOptions.scanOptions().match("sentinel:*hold:*").count(500).build())) {
            while (found.hasNext()) {
                String key = found.next();
                Matcher name = HOLD.matcher(key);
                String tokens = redis.opsForValue().get(key);
                if (name.matches() && tokens != null) {
                    reserved.merge(name.group(1) + "used:" + month, Long.parseLong(tokens), Long::sum);
                    reserved.merge(name.group(1) + name.group(2) + "used:" + month, Long.parseLong(tokens), Long::sum);
                }
            }
        }
        return reserved;
    }

    private static String teamKey(long team, String month) {
        return "sentinel:{t" + team + "}:used:" + month;
    }

    private static String appKey(long team, long app, String month) {
        return "sentinel:{t" + team + "}:a" + app + ":used:" + month;
    }
}
