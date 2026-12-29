package com.bytebyteboot.sentinel.provider;

import com.bytebyteboot.sentinel.api.exception.GatewayException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Tries the providers one after the other, and skips the ones that are known to be broken. */
@Component
public class FailoverClient {

    private static final Logger log = LoggerFactory.getLogger(FailoverClient.class);

    /** The provider's fault, so another provider may do better. A bad request would fail everywhere. */
    private static final Set<String> PROVIDER_FAULTS = Set.of("provider_timeout", "provider_unreachable",
            "provider_error", "provider_auth", "provider_rate_limited");

    public record Opened(ModelRoute route, InputStream body, boolean switched) {}

    private final ProviderClient client;
    private final Breakers breakers;

    public FailoverClient(ProviderClient client, Breakers breakers) {
        this.client = client;
        this.breakers = breakers;
    }

    public Opened open(List<ModelRoute> routes, String path, Function<ModelRoute, byte[]> bodyFor, boolean stream) {
        GatewayException last = null;
        for (ModelRoute route : routes) {
            CircuitBreaker breaker = breakers.of(route.provider());
            if (!breaker.tryAcquirePermission()) {                      // open circuit: do not even try
                last = new GatewayException(503, "provider_unavailable", "The AI provider is not healthy right now.", 10);
                continue;
            }
            long start = System.nanoTime();
            try {
                InputStream body = client.open(route, path, bodyFor.apply(route), stream);
                breaker.onSuccess(System.nanoTime() - start, TimeUnit.NANOSECONDS);
                return new Opened(route, body, route != routes.getFirst());
            } catch (GatewayException e) {
                if (!PROVIDER_FAULTS.contains(e.code())) {
                    breaker.onSuccess(System.nanoTime() - start, TimeUnit.NANOSECONDS);    // it answered, so it is alive
                    throw e;
                }
                breaker.onError(System.nanoTime() - start, TimeUnit.NANOSECONDS, e);
                log.warn("Provider {} failed ({}), {} left to try", route.provider(), e.code(),
                        routes.size() - 1 - routes.indexOf(route));
                last = e;
            } catch (RuntimeException e) {
                breaker.releasePermission();                             // our own bug, not a provider problem
                throw e;
            }
        }
        throw last;
    }

    /** A stream that broke in the middle counts as a failure too. */
    public void reportBroken(ModelRoute route) {
        breakers.of(route.provider()).onError(0, TimeUnit.NANOSECONDS, new IOException("stream broke"));
    }
}
