package com.bytebyteboot.sentinel.provider;

import com.bytebyteboot.sentinel.api.ChatRequest;
import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.provider.CallResult.Status;
import com.bytebyteboot.sentinel.usage.TokenCounter;
import com.bytebyteboot.sentinel.usage.Usage;
import com.bytebyteboot.sentinel.routing.Plan;
import com.bytebyteboot.sentinel.privacy.Mask;
import com.bytebyteboot.sentinel.privacy.PiiMasker;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** One AI call from start to end, streamed or not. */
@Component
public class ChatProxy {

    private final FailoverClient providers;
    private final StreamRelay relay;
    private final PiiMasker masker;
    private final JsonMapper json;

    public ChatProxy(FailoverClient providers, StreamRelay relay, PiiMasker masker, JsonMapper json) {
        this.providers = providers;
        this.relay = relay;
        this.masker = masker;
        this.json = json;
    }

    public Served call(Plan plan, ChatRequest chat, Mask mask, HttpServletResponse response) throws IOException {
        long start = System.nanoTime();
        FailoverClient.Opened opened = providers.open(plan.routes(), "/chat/completions",
                route -> bodyFor(route, chat), chat.stream());
        long providerNanos = System.nanoTime() - start;                  // a normal answer is complete here
        response.setHeader("X-Sentinel-Model", opened.route().upstreamModel());
        try (InputStream answer = opened.body()) {
            CallResult result = chat.stream()
                    ? stream(answer, chat, mask, response, start)
                    : whole(answer, chat, mask, response);
            if (result.status() == Status.STREAM_BROKEN) {
                providers.reportBroken(opened.route());
            }
            if (chat.stream()) {
                providerNanos = System.nanoTime() - start;               // a stream is complete only now
            }
            return new Served(result, opened.route(), opened.switched(), providerNanos);
        }
    }

    /** Only the model name is different for each provider. */
    private byte[] bodyFor(ModelRoute route, ChatRequest chat) {
        chat.body().put("model", route.upstreamModel());
        return json.writeValueAsBytes(chat.body());
    }

    private CallResult stream(InputStream answer, ChatRequest chat, Mask mask, HttpServletResponse response, long start)
            throws IOException {
        response.setStatus(200);
        response.setContentType("text/event-stream;charset=UTF-8");
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");       // tells nginx not to collect the stream
        return relay.relay(answer, response.getOutputStream(), chat.estimatedInputTokens(), chat.appWantsUsage(),
                mask, start);
    }

    private CallResult whole(InputStream answer, ChatRequest chat, Mask mask, HttpServletResponse response)
            throws IOException {
        byte[] bytes;
        JsonNode reply;
        try {
            bytes = answer.readAllBytes();
            reply = json.readTree(bytes);
        } catch (IOException | JacksonException e) {
            throw new GatewayException(502, "provider_error", "The AI provider sent a broken answer.");
        }
        JsonNode choice = reply.path("choices").path(0);
        String text = choice.path("message").path("content").asString("");
        Usage usage = Usage.from(reply.get("usage"));
        if (usage == null) {
            usage = new Usage(chat.estimatedInputTokens(), TokenCounter.estimate(text), true);
        }
        if (!mask.isEmpty()) {
            masker.restore(reply, mask);
            bytes = json.writeValueAsBytes(reply);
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
        boolean complete = choice.path("finish_reason").asString("").equals("stop") && !choice.path("message").has("tool_calls");
        return new CallResult(Status.OK, usage, null, complete ? text : null);
    }
}
