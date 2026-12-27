-- Grafana reads only these views. It can never see api_key.
CREATE SCHEMA IF NOT EXISTS reporting;

CREATE VIEW reporting.calls AS
SELECT u.occurred_at,
       t.name                           AS team,
       a.name                           AS app,
       u.feature,
       u.provider,
       u.model,
       u.status,
       u.streamed,
       u.input_tokens,
       u.output_tokens,
       u.input_tokens + u.output_tokens AS tokens,
       u.tokens_estimated,
       u.cost_micros / 1000000.0        AS cost_usd,
       u.latency_ms,
       u.first_token_ms
FROM usage_event u
         LEFT JOIN team t ON t.id = u.team_id
         LEFT JOIN app a ON a.id = u.app_id;

CREATE VIEW reporting.team_budget AS
SELECT t.name                                                                                       AS team,
       t.monthly_token_limit                                                                        AS limit_tokens,
       COALESCE(sum(u.input_tokens + u.output_tokens), 0)                                           AS used_tokens,
       round(100.0 * COALESCE(sum(u.input_tokens + u.output_tokens), 0) / t.monthly_token_limit, 1) AS used_percent
FROM team t
         LEFT JOIN usage_event u ON u.team_id = t.id
    AND u.occurred_at >= date_trunc('month', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC'
GROUP BY t.id;

CREATE VIEW reporting.alerts AS
SELECT b.created_at, b.scope, COALESCE(t.name, a.name) AS name, b.month, b.used_tokens, b.limit_tokens
FROM budget_alert b
         LEFT JOIN team t ON b.scope = 'TEAM' AND t.id = b.scope_id
         LEFT JOIN app a ON b.scope = 'APP' AND a.id = b.scope_id;

