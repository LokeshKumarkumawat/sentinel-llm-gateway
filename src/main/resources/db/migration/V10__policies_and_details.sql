-- Each app chooses its own protection.
ALTER TABLE app
    ADD COLUMN mask_pii BOOLEAN NOT NULL DEFAULT TRUE,
  ADD COLUMN injection_mode TEXT    NOT NULL DEFAULT 'MONITOR' CHECK (injection_mode IN ('OFF', 'MONITOR', 'BLOCK')),
  ADD COLUMN cache_minutes  INT     NOT NULL DEFAULT 0 CHECK (cache_minutes >= 0);
-- 0 = no cache

-- What Sentinel did with the call.
ALTER TABLE usage_event
    ADD COLUMN requested_model TEXT,                          -- "auto", for example
  ADD COLUMN route_reason    TEXT,                          -- why the router chose this model
  ADD COLUMN switched        BOOLEAN NOT NULL DEFAULT FALSE,-- another provider had to help
  ADD COLUMN masked_values   INT     NOT NULL DEFAULT 0,
  ADD COLUMN cache_hit       BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN saved_micros    BIGINT  NOT NULL DEFAULT 0;
-- what this call would have cost without the cache

-- CREATE OR REPLACE VIEW can only add columns at the end, so the old columns stay in their old order.
CREATE
OR REPLACE VIEW reporting.calls AS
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
       u.first_token_ms,
       u.requested_model,
       u.route_reason,
       u.switched,
       u.masked_values,
       u.cache_hit,
       u.saved_micros / 1000000.0       AS saved_usd
FROM usage_event u
         LEFT JOIN team t ON t.id = u.team_id
         LEFT JOIN app a ON a.id = u.app_id;

INSERT INTO model_price (provider, model, valid_from, input_usd_per_million, output_usd_per_million)
VALUES ('gemini', 'gemini-embedding-001', '2026-01-01T00:00:00Z', 0.15, 0),
       ('fake', 'fake-strong', '2026-01-01T00:00:00Z', 10.00, 20.00),
       ('fake', 'fake-embed', '2026-01-01T00:00:00Z', 0.10, 0);
