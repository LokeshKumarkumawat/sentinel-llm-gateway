-- Every row holds the hash of the row before it. Change one row, and the chain breaks there.
CREATE TABLE audit_log
(
    seq       BIGINT PRIMARY KEY,
    event_id  UUID        NOT NULL UNIQUE,
    at        TIMESTAMPTZ NOT NULL,
    actor     TEXT        NOT NULL, -- app:12 or admin
    action    TEXT        NOT NULL, -- PII_MASKED, PROMPT_BLOCKED, POST /admin/teams ...
    detail    TEXT        NOT NULL,
    prev_hash CHAR(64)    NOT NULL,
    hash      CHAR(64)    NOT NULL
);

-- Stops mistakes. It does not stop a database admin. The hashes are for that case.
CREATE FUNCTION audit_log_is_append_only() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
  RAISE
EXCEPTION 'audit_log is append-only';
END $$;
CREATE TRIGGER audit_log_append_only
    BEFORE UPDATE OR
DELETE
ON audit_log
  FOR EACH ROW EXECUTE FUNCTION audit_log_is_append_only();

CREATE VIEW reporting.audit AS
SELECT l.seq, l.at, COALESCE(t.name || ' / ' || a.name, l.actor) AS who, l.action, l.detail
FROM audit_log l
         LEFT JOIN app a ON l.actor = 'app:' || a.id
         LEFT JOIN team t ON t.id = a.team_id;
