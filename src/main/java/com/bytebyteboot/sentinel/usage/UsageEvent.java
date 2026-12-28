package com.bytebyteboot.sentinel.usage;

import java.time.Instant;
import java.util.UUID;

/**
 * The bill for one AI call. It has numbers and names only, never the prompt or the answer.
 */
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
        Integer firstTokenMs,
        Details details) {              // null in events that were written before Guide 2

    /**
     * What Sentinel did with the call. For a cache hit, "saved" holds the tokens we did not buy.
     */
    public record Details(
            String requestedModel,
            String routeReason,
            boolean switched,
            int maskedValues,
            boolean cacheHit,
            int savedInputTokens,
            int savedOutputTokens) {

        public static final Details NONE = new Details(null, null, false, 0, false, 0, 0);
    }

    /**
     * The old form without details.
     */
    public UsageEvent(UUID requestId, Instant occurredAt, long teamId, long appId, String feature, String provider,
                      String model, String status, boolean streamed, int inputTokens, int outputTokens,
                      boolean tokensEstimated, int latencyMs, Integer firstTokenMs) {
        this(requestId, occurredAt, teamId, appId, feature, provider, model, status, streamed, inputTokens,
                outputTokens, tokensEstimated, latencyMs, firstTokenMs, Details.NONE);
    }
}

