package com.bytebyteboot.sentinel.usage;

import java.time.Instant;
import java.util.UUID;

/** The bill for one AI call. It has numbers and names only, never the prompt or the answer. */
public record UsageEvent(
        UUID requestId,
        Instant occurredAt,
        long teamId,
        long appId,
        String feature,
        String provider,
        String model,
        String status,
        boolean streamed,
        int inputTokens,
        int outputTokens,
        boolean tokensEstimated,
        int latencyMs,
        Integer firstTokenMs) {}

