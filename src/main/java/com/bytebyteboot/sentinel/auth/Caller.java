package com.bytebyteboot.sentinel.auth;

/** Who is calling, and which limits apply to them. */
public record Caller(
        long teamId,
        String teamName,
        long teamTokenLimit,
        boolean allowWhenRedisIsDown,
        long appId,
        String appName,
        long appTokenLimit,
        int requestsPerMinute,
        int burst,
        boolean maskPii,
        String injectionMode,           // OFF, MONITOR or BLOCK
        int cacheMinutes) {}            // 0 = no cache

