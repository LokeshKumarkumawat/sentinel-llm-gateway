-- Who can call the gateway: a team owns apps, an app owns keys.
CREATE TABLE team
(
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name                TEXT        NOT NULL UNIQUE,
    monthly_token_limit BIGINT      NOT NULL CHECK (monthly_token_limit > 0),
    -- What to do when Redis is down. CLOSED = refuse calls. OPEN = allow, with a local limit.
    redis_down_policy   TEXT        NOT NULL DEFAULT 'CLOSED' CHECK (redis_down_policy IN ('OPEN', 'CLOSED')),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE app
(
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    team_id             BIGINT      NOT NULL REFERENCES team (id),
    name                TEXT        NOT NULL,
    monthly_token_limit BIGINT      NOT NULL CHECK (monthly_token_limit > 0),
    requests_per_minute INT         NOT NULL CHECK (requests_per_minute > 0),
    burst               INT         NOT NULL CHECK (burst > 0),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (team_id, name)
);

-- We never store the key itself, only its SHA-256 hash.
CREATE TABLE api_key
(
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    app_id     BIGINT      NOT NULL REFERENCES app (id),
    key_prefix TEXT        NOT NULL,
    key_hash   CHAR(64)    NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at TIMESTAMPTZ
);

-- Prices change. Keep every price with the date it starts.
CREATE TABLE model_price
(
    provider               TEXT           NOT NULL,
    model                  TEXT           NOT NULL,
    valid_from             TIMESTAMPTZ    NOT NULL,
    input_usd_per_million  NUMERIC(12, 6) NOT NULL,
    output_usd_per_million NUMERIC(12, 6) NOT NULL,
    PRIMARY KEY (provider, model, valid_from)
);

-- One row per AI call. request_id is the primary key, so the same event can never be counted twice.
CREATE TABLE usage_event
(
    request_id       UUID PRIMARY KEY,
    occurred_at      TIMESTAMPTZ NOT NULL,
    team_id          BIGINT      NOT NULL,
    app_id           BIGINT      NOT NULL,
    feature          TEXT        NOT NULL,
    provider         TEXT        NOT NULL,
    model            TEXT        NOT NULL,
    status           TEXT        NOT NULL,
    streamed         BOOLEAN     NOT NULL,
    input_tokens     INT         NOT NULL,
    output_tokens    INT         NOT NULL,
    tokens_estimated BOOLEAN     NOT NULL,
    cost_micros      BIGINT, -- millionths of a US dollar; NULL = we had no price
    latency_ms       INT         NOT NULL,
    first_token_ms   INT,
    recorded_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX usage_event_time ON usage_event (occurred_at);
CREATE INDEX usage_event_team_time ON usage_event (team_id, occurred_at);

CREATE TABLE budget_alert
(
    scope        TEXT        NOT NULL CHECK (scope IN ('TEAM', 'APP')),
    scope_id     BIGINT      NOT NULL,
    month        TEXT        NOT NULL,
    used_tokens  BIGINT      NOT NULL,
    limit_tokens BIGINT      NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (scope, scope_id, month)
);

