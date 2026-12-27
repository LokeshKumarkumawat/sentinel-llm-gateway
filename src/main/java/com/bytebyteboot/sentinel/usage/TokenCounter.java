package com.bytebyteboot.sentinel.usage;

import tools.jackson.databind.JsonNode;

/** Estimates tokens from text. We use it before the answer exists, and when a provider sends no usage. */
public final class TokenCounter {

    private static final int IMAGE_TOKENS = 1_000;

    private TokenCounter() {}

    /** Rule of thumb: 4 English letters are about 1 token. Hindi and other scripts need more. */
    public static int estimate(CharSequence text) {
        int ascii = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) < 128) ascii++; else other++;
        }
        return (int) Math.ceil(ascii / 4.0 + other / 1.5);
    }

    /** Estimate for the full "messages" array of a chat request. */
    public static int estimateMessages(JsonNode messages) {
        int total = 3;
        for (JsonNode message : messages) {
            total += 4;                                  // role and separators
            JsonNode content = message.path("content");
            if (content.isString()) {
                total += estimate(content.stringValue());
            }
            for (JsonNode part : content) {              // content can also be a list of parts
                total += part.has("image_url") ? IMAGE_TOKENS : estimate(part.path("text").asString(""));
            }
        }
        return total;
    }
}

