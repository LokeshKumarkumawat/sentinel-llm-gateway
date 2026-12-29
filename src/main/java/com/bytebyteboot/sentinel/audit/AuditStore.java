package com.bytebyteboot.sentinel.audit;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the audit log as a chain, and checks the chain.
 */
@Repository
public class AuditStore {

    private static final String START = "0".repeat(64);
    private static final long ONE_WRITER_LOCK = 7_310_001;

    /**
     * "ok" false: brokenAt is the first row that is not as we wrote it.
     */
    public record Check(boolean ok, long rows, Long brokenAt, String lastHash) {
    }

    private record Row(long seq, AuditEvent event, String prevHash, String hash) {
    }

    private final JdbcClient db;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final SecretKeySpec key;

    public AuditStore(JdbcClient db, TransactionTemplate transaction, JsonMapper json,
                      @Value("${sentinel.audit-key}") String auditKey) {
        if (auditKey.length() < 20) {
            throw new IllegalStateException("SENTINEL_AUDIT_KEY must have at least 20 characters");
        }
        this.db = db;
        this.transaction = transaction;
        this.json = json;
        this.key = new SecretKeySpec(auditKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /**
     * Adds one row. Safe to call twice with the same event.
     */
    public void append(AuditEvent event) {
        transaction.executeWithoutResult(status -> {
            // Two writers at once would both build on the same last row. This lock lets only one work, in the whole company.
            db.sql("SELECT 1 FROM (SELECT pg_advisory_xact_lock(:lock)) AS l").param("lock", ONE_WRITER_LOCK)
                    .query(Integer.class).single();
            boolean known = db.sql("SELECT count(*) FROM audit_log WHERE event_id = :id").param("id", event.eventId())
                    .query(Long.class).single() > 0;
            if (known) {
                return;
            }
            List<Row> last = rows("WHERE seq > :after ORDER BY seq DESC LIMIT 1", 0);
            long seq = last.isEmpty() ? 1 : last.getFirst().seq() + 1;
            String prevHash = last.isEmpty() ? START : last.getFirst().hash();
            db.sql("""
                            INSERT INTO audit_log (seq, event_id, at, actor, action, detail, prev_hash, hash)
                            VALUES (:seq, :id, :at, :actor, :action, :detail, :prev, :hash)
                            """)
                    .param("seq", seq)
                    .param("id", event.eventId())
                    .param("at", event.at().atOffset(ZoneOffset.UTC))
                    .param("actor", event.actor())
                    .param("action", event.action())
                    .param("detail", event.detail())
                    .param("prev", prevHash)
                    .param("hash", sign(seq, prevHash, event))
                    .update();
        });
    }

    /**
     * Reads the whole log and calculates every hash again.
     */
    public Check verify() {
        long rows = 0;
        String prevHash = START;
        List<Row> page;
        do {
            page = rows("WHERE seq > :after ORDER BY seq LIMIT 1000", rows);
            for (Row row : page) {
                boolean good = row.seq() == rows + 1 && row.prevHash().equals(prevHash)
                        && row.hash().equals(sign(row.seq(), prevHash, row.event()));
                if (!good) {
                    return new Check(false, rows, row.seq(), prevHash);
                }
                rows++;
                prevHash = row.hash();
            }
        } while (!page.isEmpty());
        return new Check(true, rows, null, prevHash);
    }

    private List<Row> rows(String where, long after) {
        return db.sql("SELECT seq, event_id, at, actor, action, detail, prev_hash, hash FROM audit_log " + where)
                .param("after", after)
                .query((r, n) -> new Row(r.getLong("seq"),
                        new AuditEvent(r.getObject("event_id", UUID.class), r.getObject("at", OffsetDateTime.class).toInstant(),
                                r.getString("actor"), r.getString("action"), r.getString("detail")),
                        r.getString("prev_hash"), r.getString("hash")))
                .list();
    }

    /**
     * HMAC needs our secret key. So a person who can change the table still cannot make a correct hash.
     */
    private String sign(long seq, String prevHash, AuditEvent e) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            // A JSON list keeps the fields apart. With plain text, "ab"+"c" and "a"+"bc" would look the same.
            String text = json.writeValueAsString(List.of(String.valueOf(seq), prevHash, e.eventId().toString(),
                    e.at().toString(), e.actor(), e.action(), e.detail()));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
