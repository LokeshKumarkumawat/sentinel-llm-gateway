package com.bytebyteboot.sentinel.usage;

import java.time.ZoneOffset;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class UsageStore {

    private final JdbcClient db;

    public UsageStore(JdbcClient db) {
        this.db = db;
    }

    /**
     * Returns true for a new event and false for one we already have. Saving twice is harmless.
     */
    public boolean save(UsageEvent e) {
        // Dollars per million tokens x tokens = millionths of a dollar. No rounding problems.
        return db.sql("""
                        INSERT INTO usage_event (request_id, occurred_at, team_id, app_id, feature, provider, model, status,
                                                 streamed, input_tokens, output_tokens, tokens_estimated,
                                                 latency_ms, first_token_ms, cost_micros)
                        VALUES (:id, :at, :team, :app, :feature, :provider, :model, :status,
                                :streamed, :input, :output, :estimated, :latency, :firstToken,
                                (SELECT round(:input * p.input_usd_per_million + :output * p.output_usd_per_million)
                                 FROM model_price p
                                 WHERE p.provider = :provider AND p.model = :model AND p.valid_from <= :at
                                 ORDER BY p.valid_from DESC LIMIT 1))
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


