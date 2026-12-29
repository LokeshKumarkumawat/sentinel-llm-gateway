package com.bytebyteboot.sentinel.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.config.SentinelProperties;
import com.bytebyteboot.sentinel.routing.RoutingProperties;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Two small web servers play the providers. The first one is the troublemaker. */
class FailoverClientTest {

    private final AtomicInteger callsToFirst = new AtomicInteger();
    private volatile String trouble = "";
    private HttpServer first;
    private HttpServer second;
    private List<ModelRoute> routes;
    private FailoverClient failover;

    @BeforeEach
    void start() throws Exception {
        first = server("first");
        second = server("second");
        routes = List.of(route("first", first), route("second", second));
        var config = new SentinelProperties("token", 1024, 8192, 1_000_000, 1, Duration.ofSeconds(1), Map.of(), List.of());
        var routing = new RoutingProperties(Duration.ofMillis(500), Duration.ofMillis(500), Map.of(), List.of());
        failover = new FailoverClient(new ProviderClient(JsonMapper.builder().build(), config, routing), new Breakers());
    }

    @AfterEach
    void stop() {
        first.stop(0);
        second.stop(0);
    }

    private String call(boolean stream) throws Exception {
        return new String(failover.open(routes, "/chat/completions", r -> "{}".getBytes(), stream).body().readAllBytes(),
                StandardCharsets.UTF_8);
    }

    @Test
    void usesTheFirstProviderWhenItIsHealthy() throws Exception {
        assertThat(call(false)).isEqualTo("first");
    }

    @Test
    void switchesInLessThanOneSecond() throws Exception {
        for (String kind : List.of("500", "429", "401", "silent", "empty")) {
            trouble = kind;
            long start = System.nanoTime();
            assertThat(call(true)).as(kind).isEqualTo("second");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).as(kind).isLessThan(Duration.ofSeconds(1));
        }
    }

    @Test
    void switchesWhenTheServerIsGone() throws Exception {
        first.stop(0);
        assertThat(call(true)).isEqualTo("second");
    }

    @Test
    void doesNotSwitchForABadRequest() {
        trouble = "400";
        assertThatThrownBy(() -> call(false)).isInstanceOf(GatewayException.class)
                .extracting("code").isEqualTo("provider_rejected_request");
    }

    @Test
    void stopsCallingAProviderThatKeepsFailing() throws Exception {
        trouble = "500";
        for (int i = 0; i < 30; i++) {
            assertThat(call(false)).isEqualTo("second");
        }
        assertThat(callsToFirst.get()).isEqualTo(5);       // after 5 failures the circuit is open
    }

    @Test
    void cutsAStreamThatGoesSilentInTheMiddle() {
        trouble = "stall";
        long start = System.nanoTime();
        assertThatThrownBy(() -> call(true)).hasMessageContaining("silent for too long");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    private ModelRoute route(String name, HttpServer server) {
        return new ModelRoute(name, "http://localhost:" + server.getAddress().getPort(), "key", name);
    }

    private HttpServer server(String name) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        server.createContext("/", exchange -> {
            boolean bad = name.equals("first");
            if (bad) callsToFirst.incrementAndGet();
            String kind = bad ? trouble : "";
            try (exchange) {
                if (kind.equals("silent")) Thread.sleep(3_000);
                int status = kind.matches("\\d+") ? Integer.parseInt(kind) : 200;
                exchange.sendResponseHeaders(status, 0);
                if (!kind.equals("empty")) exchange.getResponseBody().write(name.getBytes());
                exchange.getResponseBody().flush();
                if (kind.equals("stall")) Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        return server;
    }
}
