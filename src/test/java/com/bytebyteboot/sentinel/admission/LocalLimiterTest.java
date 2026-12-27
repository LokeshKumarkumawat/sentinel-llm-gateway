package com.bytebyteboot.sentinel.admission;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class LocalLimiterTest {

    private final AtomicLong clock = new AtomicLong(1_000);       // a clock we move by hand, so the test never waits
    private final LocalLimiter limiter = new LocalLimiter(clock::get);

    @Test
    void allowsTheBurstThenMakesTheAppWaitThenRefills() {
        assertThat(limiter.tryTake(1, 60, 2)).isZero();
        assertThat(limiter.tryTake(1, 60, 2)).isZero();
        assertThat(limiter.tryTake(1, 60, 2)).isEqualTo(1_000);   // 60 per minute = one new token each second

        clock.addAndGet(1_000);
        assertThat(limiter.tryTake(1, 60, 2)).isZero();
    }

    @Test
    void appsDoNotShareABucket() {
        assertThat(limiter.tryTake(1, 60, 1)).isZero();
        assertThat(limiter.tryTake(1, 60, 1)).isPositive();
        assertThat(limiter.tryTake(2, 60, 1)).isZero();
    }
}

