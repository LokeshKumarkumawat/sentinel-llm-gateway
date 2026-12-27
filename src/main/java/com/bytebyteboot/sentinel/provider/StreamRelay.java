package com.bytebyteboot.sentinel.provider;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import com.bytebyteboot.sentinel.usage.Usage;
import com.bytebyteboot.sentinel.provider.CallResult.Status;
import com.bytebyteboot.sentinel.usage.TokenCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Passes a stream from the provider to the app, piece by piece, and counts tokens on the way. */
@Component
public class StreamRelay {

    private static final Logger log = LoggerFactory.getLogger(StreamRelay.class);

    private final JsonMapper json;

    public StreamRelay(JsonMapper json) {
        this.json = json;
    }

    public CallResult relay(InputStream provider, OutputStream app, int estimatedInput, boolean appWantsUsage,
                            long startNanos) {
        StringBuilder answer = new StringBuilder();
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
                Usage usage = Usage.from(chunk.get("usage"));
                if (usage != null) {
                    realUsage = usage;                       // always keep the newest numbers
                }
                String text = textOf(chunk.path("choices").path(0).path("delta"));
                if (!text.isEmpty()) {
                    if (firstTokenMs == null) {
                        firstTokenMs = (int) ((System.nanoTime() - startNanos) / 1_000_000);
                    }
                    answer.append(text);
                }
                // We asked for the usage chunk, not the app. An app that did not ask can break on it.
                boolean onlyUsage = chunk.path("choices").isEmpty() && usage != null;
                if (!onlyUsage || appWantsUsage) {
                    send(app, data);
                }
            }
            if (status == Status.OK) {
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
        return new CallResult(status, usage, firstTokenMs);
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


