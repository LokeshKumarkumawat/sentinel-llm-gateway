package com.bytebyteboot.sentinel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The whole gateway with a real PostgreSQL, Redis and Kafka. Docker must be running. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    @Container
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0");

    private static final String ADMIN = "integration-test-admin-token";
    private static final List<String> SEEN_BY_PROVIDER = new CopyOnWriteArrayList<>();
    private static final HttpServer PROVIDER = startProvider();

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient db;

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry settings) {
        settings.add("sentinel.providers.fake.base-url", () -> "http://localhost:" + PROVIDER.getAddress().getPort() + "/v1");
        settings.add("SENTINEL_ADMIN_TOKEN", () -> ADMIN);
        settings.add("SENTINEL_AUDIT_KEY", () -> "integration-test-audit-key");
        settings.add("POSTGRES_PASSWORD", () -> "set-by-testcontainers");
        settings.add("management.server.port", () -> "0");
        settings.add("management.tracing.sampling.probability", () -> "0");
        settings.add("spring.ai.model.embedding", () -> "none");           // no 90 MB download in tests
        settings.add("spring.data.redis.timeout", () -> "5s");
        settings.add("spring.data.redis.connect-timeout", () -> "5s");
    }

    @Test
    void oneCallMakesExactlyOneBill() throws Exception {
        App app = newApp(1_000_000, 100);
        assertThat(chat(app, "Hello", 100).statusCode()).isEqualTo(200);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(bills(app)).isEqualTo(1));
        long cost = db.sql("SELECT cost_micros FROM usage_event WHERE team_id = :team").param("team", app.team())
                .query(Long.class).single();
        assertThat(cost).isEqualTo(20 * 1 + 30 * 2);
    }

    @Test
    void twoHundredCallsAtOnceNeverBreakTheBudget() throws Exception {
        App app = newApp(1_000, 1_000);
        int answered = 0;
        try (ExecutorService users = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> calls = java.util.stream.IntStream.range(0, 200)
                    .mapToObj(i -> users.submit(() -> chat(app, "Hello", 80).statusCode())).toList();
            for (Future<Integer> call : calls) {
                assertThat(call.get()).isIn(200, 402);
                if (call.get() == 200) answered++;
            }
        }
        assertThat(answered).isBetween(5, 20);                             // 50 real tokens each, and the limit is 1,000
        int expected = answered;
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(bills(app)).isEqualTo(expected));
    }

    @Test
    void personalDataNeverReachesTheProvider() throws Exception {
        App app = newApp(1_000_000, 100);
        HttpResponse<String> answer = chat(app, "My number is 98765 43210", 100);

        assertThat(SEEN_BY_PROVIDER).noneMatch(body -> body.contains("98765 43210")).anyMatch(body -> body.contains("[PHONE_1]"));
        assertThat(answer.body()).contains("98765 43210").doesNotContain("[PHONE_1]");
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            JsonNode check = send("GET", "/admin/audit/verify", "", "X-Admin-Token", ADMIN);
            assertThat(check.path("ok").booleanValue()).isTrue();
            assertThat(check.path("rows").intValue()).isPositive();
        });
    }

    // ---- helpers ----

    record App(long team, String key) {}

    private App newApp(long tokens, int burst) throws Exception {
        long team = send("POST", "/admin/teams", "{\"name\":\"team-%d\",\"monthlyTokenLimit\":%d}".formatted(System.nanoTime(), tokens),
                "X-Admin-Token", ADMIN).path("teamId").longValue();
        long app = send("POST", "/admin/teams/" + team + "/apps",
                "{\"name\":\"app\",\"monthlyTokenLimit\":%d,\"requestsPerMinute\":6000,\"burst\":%d}".formatted(tokens, burst),
                "X-Admin-Token", ADMIN).path("appId").longValue();
        return new App(team, send("POST", "/admin/apps/" + app + "/keys", "{}", "X-Admin-Token", ADMIN).path("key").stringValue());
    }

    private HttpResponse<String> chat(App app, String question, int maxTokens) throws Exception {
        String body = "{\"model\":\"fake-chat\",\"max_tokens\":%d,\"messages\":[{\"role\":\"user\",\"content\":\"%s\"}]}"
                .formatted(maxTokens, question);
        return request("POST", "/v1/chat/completions", body, "Authorization", "Bearer " + app.key());
    }

    private JsonNode send(String method, String path, String body, String header, String value) throws Exception {
        HttpResponse<String> answer = request(method, path, body, header, value);
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        return json.readTree(answer.body());
    }

    private HttpResponse<String> request(String method, String path, String body, String header, String value) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json").header(header, value)
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private long bills(App app) {
        return db.sql("SELECT count(*) FROM usage_event WHERE team_id = :team AND status = 'OK'").param("team", app.team())
                .query(Long.class).single();
    }

    private static HttpServer startProvider() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/v1/chat/completions", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                SEEN_BY_PROVIDER.add(body);
                String text = body.contains("[PHONE_1]") ? "I will call [PHONE_1]" : "Hi";
                byte[] answer = ("{\"choices\":[{\"message\":{\"content\":\"" + text + "\"},\"finish_reason\":\"stop\"}],"
                        + "\"usage\":{\"prompt_tokens\":20,\"completion_tokens\":30,\"total_tokens\":50}}").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, answer.length);
                exchange.getResponseBody().write(answer);
                exchange.close();
            });
            server.start();
            return server;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @AfterAll
    static void stopProvider() { PROVIDER.stop(0); }

    /** A tiny stand-in for the real embedding model. */
    @TestConfiguration
    static class NoRealEmbeddings {
        @Bean
        EmbeddingModel embeddingModel() {
            return new EmbeddingModel() {
                @Override
                public EmbeddingResponse call(EmbeddingRequest request) {
                    return new EmbeddingResponse(List.of(new Embedding(new float[384], 0)));
                }

                @Override
                public float[] embed(Document document) { return new float[384]; }
            };
        }
    }
}
