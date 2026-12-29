package com.bytebyteboot.sentinel.cache;

import com.bytebyteboot.sentinel.api.ChatRequest;
import com.bytebyteboot.sentinel.auth.Caller;
import com.bytebyteboot.sentinel.privacy.Mask;
import com.bytebyteboot.sentinel.provider.CallResult;
import com.bytebyteboot.sentinel.provider.ModelRoute;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Remembers answers and finds them again when somebody asks the same thing in other words.
 */
@Component
@EnableScheduling
public class SemanticCache {

    private static final Logger log = LoggerFactory.getLogger(SemanticCache.class);
    private static final int MAX_QUESTION = 600;        // the embedding model reads only about 250 words. Never compare half a question.
    private static final int MAX_ANSWER = 20_000;

    /**
     * The place of one question in the cache.
     */
    public record Key(long appId, String contextHash, String question, String vector, int minutes) {
    }

    public record Hit(String question, String answer, String provider, String model, int inputTokens, int outputTokens,
                      double similarity) {
    }

    private final JdbcClient db;
    private final EmbeddingModel embeddings;
    private final JsonMapper json;
    private final double minSimilarity;

    public SemanticCache(JdbcClient db, EmbeddingModel embeddings, JsonMapper json,
                         @Value("${sentinel.cache.min-similarity}") double minSimilarity) {
        this.db = db;
        this.embeddings = embeddings;
        this.json = json;
        this.minSimilarity = minSimilarity;
    }

    /**
     * Returns null when this call must not use the cache.
     */
    public Key keyFor(Caller caller, ChatRequest chat, Mask mask, String cacheHeader) {
        ObjectNode body = chat.body();
        if (caller.cacheMinutes() == 0 || "off".equalsIgnoreCase(cacheHeader)
                || !mask.isEmpty()                                          // personal data: never store it, never share it
                || body.has("tools")                                       // the answer depends on live data
                || body.path("temperature").asDouble(0) > 0.7) {            // the app wants a new idea each time
            return null;
        }
        JsonNode last = body.path("messages").path(body.path("messages").size() - 1);
        String question = last.path("content").asString("").strip();
        if (!last.path("role").asString("").equals("user") || question.length() < 10 || question.length() > MAX_QUESTION) {
            return null;
        }
        try {
            String vector = Arrays.toString(embeddings.embed(question));
            return new Key(caller.appId(), contextHash(body), question, vector, caller.cacheMinutes());
        } catch (RuntimeException e) {
            log.warn("Cache skipped: {}", e.toString());                    // a broken cache must never break a call
            return null;
        }
    }

    public Hit find(Key key) {
        if (key == null) {
            return null;
        }
        try {
            return db.sql("""
                            SELECT question, answer, provider, model, input_tokens, output_tokens,
                                   1 - (embedding <=> CAST(:vector AS vector)) AS similarity
                            FROM semantic_cache
                            WHERE app_id = :app AND context_hash = :context AND expires_at > now()
                            ORDER BY embedding <=> CAST(:vector AS vector) LIMIT 5
                            """)
                    .param("vector", key.vector())
                    .param("app", key.appId())
                    .param("context", key.contextHash())
                    .query((r, n) -> new Hit(r.getString("question"), r.getString("answer"), r.getString("provider"),
                            r.getString("model"), r.getInt("input_tokens"), r.getInt("output_tokens"), r.getDouble("similarity")))
                    .list().stream()
                    .filter(hit -> hit.similarity() >= minSimilarity && SameQuestion.check(key.question(), hit.question()))
                    .findFirst().orElse(null);
        } catch (RuntimeException e) {
            log.warn("Cache lookup failed: {}", e.toString());
            return null;
        }
    }

    public void save(Key key, CallResult result, ModelRoute route) {
        if (key == null || result.answer() == null || result.answer().isBlank() || result.answer().length() > MAX_ANSWER) {
            return;
        }
        try {
            db.sql("""
                            INSERT INTO semantic_cache (app_id, context_hash, question, embedding, answer, provider, model,
                                                        input_tokens, output_tokens, expires_at)
                            VALUES (:app, :context, :question, CAST(:vector AS vector), :answer, :provider, :model,
                                    :input, :output, :expires)
                            """)
                    .param("app", key.appId())
                    .param("context", key.contextHash())
                    .param("question", key.question())
                    .param("vector", key.vector())
                    .param("answer", result.answer())
                    .param("provider", route.provider())
                    .param("model", route.upstreamModel())
                    .param("input", result.usage().inputTokens())
                    .param("output", result.usage().outputTokens())
                    .param("expires", Instant.now().plusSeconds(key.minutes() * 60L).atOffset(ZoneOffset.UTC))
                    .update();
        } catch (RuntimeException e) {
            log.warn("Cache save failed: {}", e.toString());
        }
    }

    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void deleteOldAnswers() {
        db.sql("DELETE FROM semantic_cache WHERE expires_at < now()").update();
    }

    /**
     * The system prompt, the older messages, the model name and all settings. If any of them differs, it is another question.
     */
    private String contextHash(ObjectNode body) {
        ObjectNode context = body.deepCopy();
        context.remove("stream");
        context.remove("stream_options");
        ArrayNode messages = (ArrayNode) context.get("messages");
        messages.remove(messages.size() - 1);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(json.writeValueAsString(context).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
