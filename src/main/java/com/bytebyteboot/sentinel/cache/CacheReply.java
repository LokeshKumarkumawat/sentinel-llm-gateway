package com.bytebyteboot.sentinel.cache;

import com.bytebyteboot.sentinel.api.ChatRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Sends a remembered answer in the same form that a provider would use. The app sees no difference.
 */
@Component
public class CacheReply {

    private final JsonMapper json;

    public CacheReply(JsonMapper json) {
        this.json = json;
    }

    public void send(SemanticCache.Hit hit, UUID requestId, ChatRequest chat, HttpServletResponse response) throws IOException {
        response.setStatus(200);
        response.setHeader("X-Sentinel-Cache", "hit");
        response.setHeader("X-Sentinel-Model", hit.model());
        StringBuilder out = new StringBuilder();
        if (chat.stream()) {
            response.setContentType("text/event-stream;charset=UTF-8");
            ObjectNode words = frame(requestId, hit, "chat.completion.chunk");
            choice(words, null).putObject("delta").put("role", "assistant").put("content", hit.answer());
            ObjectNode end = frame(requestId, hit, "chat.completion.chunk");
            choice(end, "stop").putObject("delta");
            out.append("data: ").append(words).append("\n\ndata: ").append(end).append("\n\n");
            if (chat.appWantsUsage()) {
                ObjectNode usage = frame(requestId, hit, "chat.completion.chunk");
                usage.putArray("choices");
                out.append("data: ").append(noTokens(usage)).append("\n\n");
            }
            out.append("data: [DONE]\n\n");
        } else {
            response.setContentType("application/json;charset=UTF-8");
            ObjectNode reply = frame(requestId, hit, "chat.completion");
            choice(reply, "stop").putObject("message").put("role", "assistant").put("content", hit.answer());
            out.append(noTokens(reply));
        }
        response.getOutputStream().write(out.toString().getBytes(StandardCharsets.UTF_8));
        response.flushBuffer();
    }

    private ObjectNode frame(UUID requestId, SemanticCache.Hit hit, String kind) {
        return json.createObjectNode().put("id", "cache-" + requestId).put("object", kind)
                .put("created", System.currentTimeMillis() / 1000).put("model", hit.model());
    }

    private static ObjectNode choice(ObjectNode frame, String finishReason) {
        return frame.putArray("choices").addObject().put("index", 0).put("finish_reason", finishReason);
    }

    private static ObjectNode noTokens(ObjectNode frame) {
        frame.putObject("usage").put("prompt_tokens", 0).put("completion_tokens", 0).put("total_tokens", 0);
        return frame;
    }
}
