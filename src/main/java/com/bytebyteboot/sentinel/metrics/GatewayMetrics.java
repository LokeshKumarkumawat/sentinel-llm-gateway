package com.bytebyteboot.sentinel.metrics;

import com.bytebyteboot.sentinel.config.SentinelProperties;
import com.bytebyteboot.sentinel.provider.Breakers;
import com.bytebyteboot.sentinel.provider.CallResult;
import com.bytebyteboot.sentinel.provider.Served;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

/**
 * All numbers of the gateway in one place. Team and app names are not labels here: every label value makes
 * a new time series, and a thousand apps would fill the memory of Prometheus. Those questions go to PostgreSQL.
 */
@Component
public class GatewayMetrics {

    /**
     * Any piece of work, also one that throws a checked exception.
     */
    @FunctionalInterface
    public interface Work<T, E extends Exception> {
        T run() throws E;
    }

    private final MeterRegistry meters;
    private final ObservationRegistry observations;

    public GatewayMetrics(MeterRegistry meters, ObservationRegistry observations, Breakers breakers, SentinelProperties config) {
        this.meters = meters;
        this.observations = observations;
        List<String> names = new ArrayList<>(config.providers().keySet());
        names.add("redis");
        for (String name : names) {
            Gauge.builder("sentinel.circuit.open", () -> breakers.of(name).getState() == CircuitBreaker.State.OPEN ? 1 : 0)
                    .tag("name", name).description("1 = we do not call it right now").register(meters);
        }
    }

    /**
     * Runs one step of a call, and measures it as a metric and as a span.
     */
    public <T, E extends Exception> T stage(String name, Work<T, E> work) throws E {
        return Observation.createNotStarted("sentinel.stage", observations)
                .contextualName("sentinel " + name)
                .lowCardinalityKeyValue("stage", name)
                .observeChecked(work::run);
    }

    public void finished(Served served, boolean fromCache, long totalNanos) {
        meters.counter("sentinel.calls", "provider", served.route().provider(), "status", served.call().status().name(),
                "cache", String.valueOf(fromCache), "switched", String.valueOf(served.switched())).increment();
        // The most important number of a gateway: how much time do WE add?
        if (!fromCache && served.call().status() == CallResult.Status.OK) {
            meters.timer("sentinel.overhead").record(Math.max(0, totalNanos - served.providerNanos()), TimeUnit.NANOSECONDS);
        }
    }

    public void refused(String code) {
        meters.counter("sentinel.refused", "code", code).increment();
    }
}
