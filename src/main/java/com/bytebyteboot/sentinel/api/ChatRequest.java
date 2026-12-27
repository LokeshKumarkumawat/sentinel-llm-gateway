package com.bytebyteboot.sentinel.api;

import tools.jackson.databind.node.ObjectNode;

/** A checked chat request. "body" is ready to send, only the model name still has to be replaced. */
public record ChatRequest(
        String model,
        boolean stream,
        boolean appWantsUsage,
        int estimatedInputTokens,
        int maxOutputTokens,
        ObjectNode body) {

    /** The most this call can cost. We reserve this much before we call the provider. */
    public long worstCaseTokens() {
        return (long) estimatedInputTokens + maxOutputTokens;
    }
}

