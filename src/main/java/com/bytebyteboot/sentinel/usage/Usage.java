package com.bytebyteboot.sentinel.usage;

import tools.jackson.databind.JsonNode;

public record Usage(int inputTokens, int outputTokens, boolean estimated) {

    public static final Usage NONE = new Usage(0, 0, false);

    public int total() {
        return inputTokens + outputTokens;
    }

    /** Reads the "usage" object of a provider. Returns null when it is not there. */
    public static Usage from(JsonNode usage) {
        if (usage == null || !usage.has("prompt_tokens")) {
            return null;
        }
        int input = usage.path("prompt_tokens").asInt(0);
        int output = usage.path("completion_tokens").asInt(0);
        // Some models "think" first. That can be missing in completion_tokens but is in total_tokens, and it costs money.
        int total = usage.path("total_tokens").asInt(0);
        return new Usage(input, Math.max(output, total - input), false);
    }
}


