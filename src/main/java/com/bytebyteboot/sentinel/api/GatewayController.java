package com.bytebyteboot.sentinel.api;

import com.bytebyteboot.sentinel.admission.AdmissionService;
import com.bytebyteboot.sentinel.admission.Reservation;
import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.auth.ApiKeyService;
import com.bytebyteboot.sentinel.auth.Caller;
import com.bytebyteboot.sentinel.config.SentinelProperties;
import com.bytebyteboot.sentinel.provider.CallResult;
import com.bytebyteboot.sentinel.provider.ChatProxy;
import com.bytebyteboot.sentinel.provider.ModelCatalog;
import com.bytebyteboot.sentinel.provider.ModelRoute;
import com.bytebyteboot.sentinel.usage.UsageEvent;
import com.bytebyteboot.sentinel.usage.UsagePublisher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class GatewayController {

    private final ApiKeyService apiKeys;
    private final ChatRequestParser parser;
    private final ModelCatalog models;
    private final AdmissionService admission;
    private final ChatProxy proxy;
    private final UsagePublisher usage;
    private final int maxBodyBytes;

    public GatewayController(ApiKeyService apiKeys, ChatRequestParser parser, ModelCatalog models,
                             AdmissionService admission, ChatProxy proxy, UsagePublisher usage,
                             SentinelProperties config) {
        this.apiKeys = apiKeys;
        this.parser = parser;
        this.models = models;
        this.admission = admission;
        this.proxy = proxy;
        this.usage = usage;
        this.maxBodyBytes = config.maxBodyBytes();
    }

    @PostMapping("/v1/chat/completions")
    public void chat(HttpServletRequest request, HttpServletResponse response) throws IOException {
        // We make the id ourselves. If the app could choose it, it could send the same id twice and pay once.
        UUID requestId = UUID.randomUUID();
        response.setHeader("X-Request-Id", requestId.toString());

        Caller caller = apiKeys.authenticate(request.getHeader("Authorization"));     // 1. who are you?
        ChatRequest chat = parser.parse(readBody(request));                           // 2. is the request fine?
        ModelRoute route = models.route(chat.model());                                // 3. where does it go?
        Reservation reservation = admission.admit(caller, requestId, chat.worstCaseTokens());   // 4. may it go?

        Instant startedAt = Instant.now();
        long start = System.nanoTime();
        CallResult result = CallResult.PROVIDER_FAILED;
        try {
            result = proxy.call(route, chat, response);                               // 5. call and stream
        } finally {                                                                   // 6. always settle and report
            int latencyMs = (int) ((System.nanoTime() - start) / 1_000_000);
            admission.settle(reservation, result.usage().total());
            usage.publish(new UsageEvent(requestId, startedAt, caller.teamId(), caller.appId(), feature(request),
                    route.provider(), route.upstreamModel(), result.status().name(), chat.stream(),
                    result.usage().inputTokens(), result.usage().outputTokens(), result.usage().estimated(),
                    latencyMs, result.firstTokenMs()));
        }
    }

    /** Some tools ask for the model list before they start. */
    @GetMapping("/v1/models")
    public Map<String, Object> models(HttpServletRequest request) {
        apiKeys.authenticate(request.getHeader("Authorization"));
        List<Map<String, String>> list = models.names().stream()
                .map(name -> Map.of("id", name, "object", "model", "owned_by", "sentinel"))
                .toList();
        return Map.of("object", "list", "data", list);
    }

    private byte[] readBody(HttpServletRequest request) throws IOException {
        byte[] body = request.getInputStream().readNBytes(maxBodyBytes + 1);
        if (body.length > maxBodyBytes) {
            throw new GatewayException(413, "body_too_large", "The request is larger than " + maxBodyBytes + " bytes.");
        }
        return body;
    }

    /** Which feature of the app made this call. Only short, simple names, because it goes into reports. */
    private static String feature(HttpServletRequest request) {
        String feature = request.getHeader("X-Sentinel-Feature");
        return feature != null && feature.matches("[a-zA-Z0-9_-]{1,50}") ? feature : "default";
    }
}

