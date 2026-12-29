CREATE
EXTENSION IF NOT EXISTS vector;

CREATE TABLE semantic_cache
(
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    app_id        BIGINT      NOT NULL REFERENCES app (id),
    context_hash  CHAR(64)    NOT NULL, -- everything in the request except the last question
    question      TEXT        NOT NULL,
    embedding     vector(384) NOT NULL, -- the meaning of the question as 384 numbers
    answer        TEXT        NOT NULL,
    provider      TEXT        NOT NULL,
    model         TEXT        NOT NULL,
    input_tokens  INT         NOT NULL,
    output_tokens INT         NOT NULL,
    expires_at    TIMESTAMPTZ NOT NULL
);

-- No vector index, on purpose. First we take only the rows of one app and one context, and that is a short list.
-- Postgres compares all of them exactly. A vector index is faster on millions of rows, but it can miss the best one.
CREATE INDEX semantic_cache_lookup ON semantic_cache (app_id, context_hash, expires_at);
CREATE INDEX semantic_cache_expiry ON semantic_cache (expires_at);
