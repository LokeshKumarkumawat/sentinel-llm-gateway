package com.bytebyteboot.sentinel.provider;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import com.bytebyteboot.sentinel.privacy.Mask;
import com.bytebyteboot.sentinel.privacy.StreamUnmasker;
import com.bytebyteboot.sentinel.usage.Usage;
import com.bytebyteboot.sentinel.provider.CallResult.Status;
import com.bytebyteboot.sentinel.usage.TokenCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.HashMap;
import java.util.Map;
import tools.jackson.databind.node.ObjectNode;

/** Passes a stream from the provider to the app, piece by piece. Counts tokens and puts hidden values back on the way. */
@Component
public class StreamRelay {

    private static final Logger log = LoggerFactory.getLogger(StreamRelay.class);

    private final JsonMapper json;

    public StreamRelay(JsonMapper json) {
        this.json = json;
    }

    public CallResult relay(InputStream provider, OutputStream app, int estimatedInput, boolean appWantsUsage,
                            Mask mask, long startNanos) {
        StringBuilder answer = new StringBuilder();
        Map<String, StreamUnmasker> unmaskers = new HashMap<>();
        String finishReason = "";
        boolean plainText = true;
        Usage realUsage = null;
        Integer firstTokenMs = null;
        Status status = Status.STREAM_BROKEN;               // stays like this unless we see [DONE]

        try (BufferedReader lines = new BufferedReader(new InputStreamReader(provider, StandardCharsets.UTF_8))) {
            String line;
            while ((line = lines.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;                                // empty lines and comments
                }
                String data = line.substring(5).strip();
                if (data.equals("[DONE]")) {
                    status = Status.OK;
                    break;
                }
                JsonNode chunk = json.readTree(data);
                JsonNode choice = chunk.path("choices").path(0);
                Usage usage = Usage.from(chunk.get("usage"));
                if (usage != null) {
                    realUsage = usage;                       // always keep the newest numbers
                }
                finishReason = choice.path("finish_reason").asString(finishReason);
                plainText &= !choice.path("delta").has("tool_calls");
                String text = textOf(choice.path("delta"));
                if (!text.isEmpty()) {
                    if (firstTokenMs == null) {
                        firstTokenMs = (int) ((System.nanoTime() - startNanos) / 1_000_000);
                    }
                    answer.append(text);
                }
                // We asked for the usage chunk, not the app. An app that did not ask can break on it.
                boolean onlyUsage = chunk.path("choices").isEmpty() && usage != null;
                if (!onlyUsage || appWantsUsage) {
                    send(app, mask.isEmpty() ? data : restore(chunk, mask, unmaskers));
                }
            }
            if (status == Status.OK) {
                String rest = unmaskers.containsKey("content") ? unmaskers.get("content").finish() : "";
                if (!rest.isEmpty()) {                       // the answer really ended with something like "[PHO"
                    send(app, "{\"choices\":[{\"index\":0,\"delta\":{\"content\":" + json.writeValueAsString(rest) + "}}]}");
                }
                send(app, "[DONE]");
            }
        } catch (AppLeftException e) {
            status = Status.APP_LEFT;                        // closing the provider stream also stops the spending
        } catch (IOException | JacksonException e) {
            log.warn("Provider stream broke: {}", e.toString());
        }

        if (status == Status.STREAM_BROKEN) {
            tellAppItBroke(app);
        }
        Usage usage = realUsage != null ? realUsage : new Usage(estimatedInput, TokenCounter.estimate(answer), true);
        boolean complete = status == Status.OK && plainText && finishReason.equals("stop");
        return new CallResult(status, usage, firstTokenMs, complete ? answer.toString() : null);
    }

    /** Each text of the stream has its own unmasker: the answer, the visible thinking, and every tool call. */
    private String restore(JsonNode chunk, Mask mask, Map<String, StreamUnmasker> unmaskers) {
        if (chunk.path("choices").path(0).path("delta") instanceof ObjectNode delta) {
            for (String field : new String[] {"content", "reasoning"}) {
                restoreField(delta, field, field, mask, unmaskers);
            }
            for (JsonNode call : delta.path("tool_calls")) {
                if (call.path("function") instanceof ObjectNode function) {
                    restoreField(function, "arguments", "tool" + call.path("index").asInt(0), mask, unmaskers);
                }
            }
        }
        return json.writeValueAsString(chunk);
    }

    private static void restoreField(ObjectNode node, String field, String key, Mask mask,
                                     Map<String, StreamUnmasker> unmaskers) {
        if (node.path(field).isString()) {
            String piece = node.get(field).stringValue();
            node.put(field, unmaskers.computeIfAbsent(key, k -> new StreamUnmasker(mask)).push(piece));
        }
    }

    /** All text the provider bills as output: the answer, visible thinking, and tool call arguments. */
    private static String textOf(JsonNode delta) {
        StringBuilder text = new StringBuilder(delta.path("content").asString(""));
        text.append(delta.path("reasoning").asString(""));
        for (JsonNode call : delta.path("tool_calls")) {
            text.append(call.path("function").path("name").asString(""));
            text.append(call.path("function").path("arguments").asString(""));
        }
        return text.toString();
    }

    private static void send(OutputStream app, String data) {
        try {
            app.write(("data: " + data + "\n\n").getBytes(StandardCharsets.UTF_8));
            app.flush();                                     // without flush the user sees nothing until the end
        } catch (IOException e) {
            throw new AppLeftException();
        }
    }

    private static void tellAppItBroke(OutputStream app) {
        try {
            send(app, "{\"error\":{\"message\":\"The AI provider stopped in the middle of the answer.\","
                    + "\"type\":\"sentinel_error\",\"code\":\"stream_broken\"}}");
        } catch (AppLeftException e) {
            log.debug("App already left");
        }
    }

    private static class AppLeftException extends RuntimeException {}
}