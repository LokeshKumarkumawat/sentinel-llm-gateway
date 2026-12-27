package com.bytebyteboot.sentinel.api;

import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.config.SentinelProperties;
import com.bytebyteboot.sentinel.usage.TokenCounter;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
public class ChatRequestParser {

    private final JsonMapper json;
    private final SentinelProperties config;

    public ChatRequestParser(JsonMapper json, SentinelProperties config) {
        this.json = json;
        this.config = config;
    }

    public ChatRequest parse(byte[] bytes) {
        if (!(read(bytes) instanceof ObjectNode body)) {
            throw badRequest("The body must be a JSON object.");
        }
        String model = body.path("model").asString("");
        if (model.isBlank()) {
            throw badRequest("Field 'model' is required.");
        }
        JsonNode messages = body.path("messages");
        if (!messages.isArray() || messages.isEmpty()) {
            throw badRequest("Field 'messages' must be a list with at least one message.");
        }
        if (body.path("n").asInt(1) != 1) {
            throw badRequest("Only n = 1 is supported.");
        }

        // Every call gets an upper limit, so one call can never cost more than we reserved.
        String limitField = body.has("max_completion_tokens") ? "max_completion_tokens" : "max_tokens";
        int asked = body.path(limitField).asInt(config.defaultMaxTokens());
        int maxOutput = Math.min(Math.max(asked, 1), config.maxTokensCap());
        body.put(limitField, maxOutput);

        boolean stream = body.path("stream").asBoolean(false);
        boolean appWantsUsage = body.path("stream_options").path("include_usage").asBoolean(false);
        if (stream) {
            // Ask the provider to send the real token numbers at the end of the stream.
            ObjectNode options = body.path("stream_options") instanceof ObjectNode o ? o : body.putObject("stream_options");
            options.put("include_usage", true);
        }
        int inputTokens = TokenCounter.estimateMessages(messages)
                + (body.has("tools") ? TokenCounter.estimate(body.get("tools").toString()) : 0);
        return new ChatRequest(model, stream, appWantsUsage, inputTokens, maxOutput, body);
    }

    private JsonNode read(byte[] bytes) {
        try {
            return json.readTree(bytes);
        } catch (JacksonException e) {
            throw badRequest("The body is not valid JSON.");
        }
    }

    private static GatewayException badRequest(String message) {
        return new GatewayException(400, "invalid_request", message);
    }
}

