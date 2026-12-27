package com.bytebyteboot.sentinel.admission;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** A small token bucket in memory. We use it only while Redis is down, and only for teams that allow it. */
public class LocalLimiter {

    private static final class Bucket {
        double tokens;
        long at;
    }

    private final Map<Long, Bucket> buckets = new ConcurrentHashMap<>();
    private final LongSupplier clockMillis;

    public LocalLimiter(LongSupplier clockMillis) {
        this.clockMillis = clockMillis;
    }

    /** Returns 0 when the call may go, else how many milliseconds to wait. */
    public long tryTake(long appId, double requestsPerMinute, double burst) {
        long now = clockMillis.getAsLong();
        double perMs = requestsPerMinute / 60_000;
        Bucket bucket = buckets.computeIfAbsent(appId, id -> {
            Bucket fresh = new Bucket();
            fresh.tokens = burst;
            fresh.at = now;
            return fresh;
        });
        synchronized (bucket) {
            bucket.tokens = Math.min(burst, bucket.tokens + Math.max(0, now - bucket.at) * perMs);
            bucket.at = now;
            if (bucket.tokens >= 1) {
                bucket.tokens -= 1;
                return 0;
            }
            return (long) Math.ceil((1 - bucket.tokens) / perMs);
        }
    }
}


