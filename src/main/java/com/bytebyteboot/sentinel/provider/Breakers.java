package com.bytebyteboot.sentinel.provider;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** One circuit breaker per provider, and one for Redis. */
@Component
public class Breakers {

    private static final Logger log = LoggerFactory.getLogger(Breakers.class);

    private final CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
            .slidingWindowSize(20)                                  // look at the last 20 calls
            .minimumNumberOfCalls(5)                                // do not judge before 5 calls
            .failureRateThreshold(50)                               // half of them failed: open, stop calling
            .waitDurationInOpenState(Duration.ofSeconds(10))        // rest for 10 seconds
            .permittedNumberOfCallsInHalfOpenState(3)               // then try 3 calls
            .build());

    public Breakers() {
        registry.getEventPublisher().onEntryAdded(added -> added.getAddedEntry().getEventPublisher()
                .onStateTransition(change -> log.warn("CIRCUIT {}: {}", change.getCircuitBreakerName(),
                        change.getStateTransition())));
    }

    public CircuitBreaker of(String name) {
        return registry.circuitBreaker(name);
    }
}
