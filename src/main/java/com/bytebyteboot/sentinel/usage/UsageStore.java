package com.bytebyteboot.sentinel.usage;

import java.time.ZoneOffset;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class UsageStore {

    private final JdbcClient db;
    private final TransactionTemplate transaction;

    public UsageStore(JdbcClient db, TransactionTemplate transaction) {
        this.db = db;
        this.transaction = transaction;
    }

    /** Many bills with one commit. The commit is the slow part, because the database waits for the disk. */
    public void saveAll(List<UsageEvent> events) {
        transaction.executeWithoutResult(status -> events.forEach(this::save));
    }

    /** Returns true for a new event and false for one we already have. Saving twice is harmless. */
    public boolean save(UsageEvent e) {
        UsageEvent.Details d = e.details() == null ? UsageEvent.Details.NONE : e.details();
        // Dollars per million tokens x tokens = millionths of a dollar. No rounding problems.
        // The price is looked up once and used twice: for the cost, and for what the cache saved.
        return db.sql("""
                        WITH price AS (
                          SELECT input_usd_per_million AS i, output_usd_per_million AS o
                          FROM model_price
                          WHERE provider = :provider AND model = :model AND valid_from <= :at
                          ORDER BY valid_from DESC LIMIT 1
                        )
                        INSERT INTO usage_event (request_id, occurred_at, team_id, app_id, feature, provider, model, status,
                                                 streamed, input_tokens, output_tokens, tokens_estimated,
                                                 latency_ms, first_token_ms, requested_model, route_reason, switched,
                                                 masked_values, cache_hit, cost_micros, saved_micros)
                        VALUES (:id, :at, :team, :app, :feature, :provider, :model, :status,
                                :streamed, :input, :output, :estimated, :latency, :firstToken, :requested, :reason, :switched,
                                :masked, :cacheHit, (SELECT round(:input * i + :output * o) FROM price),
                                COALESCE((SELECT round(:savedInput * i + :savedOutput * o) FROM price), 0))
                        ON CONFLICT (request_id) DO NOTHING
                        """)
                .param("id", e.requestId())
                .param("at", e.occurredAt().atOffset(ZoneOffset.UTC))
                .param("team", e.teamId())
                .param("app", e.appId())
                .param("feature", e.feature())
                .param("provider", e.provider())
                .param("model", e.model())
                .param("status", e.status())
                .param("streamed", e.streamed())
                .param("input", e.inputTokens())
                .param("output", e.outputTokens())
                .param("estimated", e.tokensEstimated())
                .param("latency", e.latencyMs())
                .param("firstToken", e.firstTokenMs())
                .param("requested", d.requestedModel())
                .param("reason", d.routeReason())
                .param("switched", d.switched())
                .param("masked", d.maskedValues())
                .param("cacheHit", d.cacheHit())
                .param("savedInput", d.savedInputTokens())
                .param("savedOutput", d.savedOutputTokens())
                .update() == 1;
    }

    public void save(BudgetAlert a) {
        db.sql("""
                        INSERT INTO budget_alert (scope, scope_id, month, used_tokens, limit_tokens)
                        VALUES (:scope, :id, :month, :used, :limit)
                        ON CONFLICT (scope, scope_id, month) DO NOTHING
                        """)
                .param("scope", a.scope())
                .param("id", a.scopeId())
                .param("month", a.month())
                .param("used", a.usedTokens())
                .param("limit", a.limitTokens())
                .update();
    }
}


