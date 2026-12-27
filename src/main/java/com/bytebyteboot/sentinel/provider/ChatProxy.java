package com.bytebyteboot.sentinel.provider;

import com.bytebyteboot.sentinel.api.ChatRequest;
import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.provider.CallResult.Status;
import com.bytebyteboot.sentinel.usage.TokenCounter;
import com.bytebyteboot.sentinel.usage.Usage;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** One provider call from start to end, streamed or not. */
@Component
public class ChatProxy {

    private final ProviderClient provider;
    private final StreamRelay relay;
    private final JsonMapper json;

    public ChatProxy(ProviderClient provider, StreamRelay relay, JsonMapper json) {
        this.provider = provider;
        this.relay = relay;
        this.json = json;
    }

    public CallResult call(ModelRoute route, ChatRequest chat, HttpServletResponse response) throws IOException {
        chat.body().put("model", route.upstreamModel());
        byte[] body = json.writeValueAsBytes(chat.body());
        long start = System.nanoTime();
        try (InputStream answer = provider.send(route, body, chat.stream())) {
            return chat.stream() ? stream(answer, chat, response, start) : whole(answer, chat, response);
        }
    }

    private CallResult stream(InputStream answer, ChatRequest chat, HttpServletResponse response, long start)
            throws IOException {
        response.setStatus(200);
        response.setContentType("text/event-stream;charset=UTF-8");
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");       // tells nginx not to collect the stream
        return relay.relay(answer, response.getOutputStream(), chat.estimatedInputTokens(), chat.appWantsUsage(), start);
    }

    private CallResult whole(InputStream answer, ChatRequest chat, HttpServletResponse response) throws IOException {
        byte[] bytes;
        JsonNode reply;
        try {
            bytes = answer.readAllBytes();
            reply = json.readTree(bytes);
        } catch (IOException | JacksonException e) {
            throw new GatewayException(502, "provider_error", "The AI provider sent a broken answer.");
        }
        Usage usage = Usage.from(reply.get("usage"));
        if (usage == null) {
            String text = reply.path("choices").path(0).path("message").path("content").asString("");
            usage = new Usage(chat.estimatedInputTokens(), TokenCounter.estimate(text), true);
        }
        response.setStatus(200);
        response.setContentType("application/json;charset=UTF-8");
        response.setContentLength(bytes.length);
        try {
            response.getOutputStream().write(bytes);
            response.flushBuffer();                          // the app has its answer, our bookkeeping comes after
        } catch (IOException e) {
            return new CallResult(Status.APP_LEFT, usage, null);
        }
        return new CallResult(Status.OK, usage, null);
    }
}

