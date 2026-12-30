package com.bytebyteboot.sentinel.api;

import com.bytebyteboot.sentinel.admission.AdmissionService;
import com.bytebyteboot.sentinel.admission.Reservation;
import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.auth.ApiKeyService;
import com.bytebyteboot.sentinel.auth.Caller;
import com.bytebyteboot.sentinel.config.SentinelProperties;
import com.bytebyteboot.sentinel.provider.CallResult;
import com.bytebyteboot.sentinel.provider.ChatProxy;
import com.bytebyteboot.sentinel.provider.Served;
import com.bytebyteboot.sentinel.routing.Plan;
import com.bytebyteboot.sentinel.routing.Router;
import com.bytebyteboot.sentinel.usage.UsageEvent.Details;
import com.bytebyteboot.sentinel.usage.UsageEvent;
import com.bytebyteboot.sentinel.usage.UsagePublisher;
import com.bytebyteboot.sentinel.guard.PromptGuard;
import com.bytebyteboot.sentinel.privacy.Mask;
import com.bytebyteboot.sentinel.usage.Usage;
import com.bytebyteboot.sentinel.provider.ModelRoute;
import com.bytebyteboot.sentinel.cache.CacheReply;
import com.bytebyteboot.sentinel.cache.SemanticCache;
import com.bytebyteboot.sentinel.metrics.GatewayMetrics;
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
    private final Router router;
    private final PromptGuard guard;
    private final SemanticCache cache;
    private final CacheReply cacheReply;
    private final AdmissionService admission;
    private final ChatProxy proxy;
    private final UsagePublisher usage;
    private final GatewayMetrics metrics;
    private final int maxBodyBytes;

    public GatewayController(ApiKeyService apiKeys, ChatRequestParser parser, Router router,
                             PromptGuard guard, SemanticCache cache, CacheReply cacheReply, AdmissionService admission, ChatProxy proxy, UsagePublisher usage,
                             GatewayMetrics metrics, SentinelProperties config) {
        this.apiKeys = apiKeys;
        this.parser = parser;
        this.router = router;
        this.guard = guard;
        this.cache = cache;
        this.cacheReply = cacheReply;
        this.admission = admission;
        this.proxy = proxy;
        this.usage = usage;
        this.metrics = metrics;
        this.maxBodyBytes = config.maxBodyBytes();
    }

    @PostMapping("/v1/chat/completions")
    public void chat(HttpServletRequest request, HttpServletResponse response) throws IOException {
        // We make the id ourselves. If the app could choose it, it could send the same id twice and pay once.
        UUID requestId = UUID.randomUUID();
        response.setHeader("X-Request-Id", requestId.toString());
        Instant startedAt = Instant.now();
        long start = System.nanoTime();

        // metrics.stage measures each step. The same line makes a metric for Prometheus and a span for the trace.
        Caller caller = metrics.stage("key", () -> apiKeys.authenticate(request.getHeader("Authorization")));   // 1. who are you?
        ChatRequest chat = metrics.stage("parse", () -> parser.parse(readBody(request, maxBodyBytes)));         // 2. is it fine?
        Plan plan = metrics.stage("route", () -> router.plan(chat));                                            // 3. where can it go?
        Mask mask = metrics.stage("guard", () -> guard.check(caller, requestId, chat));                         // 4. hide personal data

        SemanticCache.Key cacheKey = metrics.stage("embed",
                () -> cache.keyFor(caller, chat, mask, request.getHeader("X-Sentinel-Cache")));
        SemanticCache.Hit hit = metrics.stage("cache", () -> cache.find(cacheKey));                             // 5. do we know the answer?
        if (hit != null) {
            metrics.stage("gate", () -> admission.admit(caller, requestId, 0));                                 //    0 tokens: only the speed counts
            cacheReply.send(hit, requestId, chat, response);
            Served fromCache = new Served(new CallResult(CallResult.Status.OK, Usage.NONE, null),
                    new ModelRoute(hit.provider(), "", "", hit.model()), false);
            metrics.finished(fromCache, true, System.nanoTime() - start);
            usage.publish(event(requestId, startedAt, caller, request, chat, fromCache, millisSince(start),
                    new Details(chat.model(), "cache", false, 0, true, hit.inputTokens(), hit.outputTokens())));
            return;
        }
        response.setHeader("X-Sentinel-Cache", cacheKey == null ? "skip" : "miss");
        Reservation reservation = metrics.stage("gate",
                () -> admission.admit(caller, requestId, chat.worstCaseTokens()));                              // 6. may it go?

        Served served = new Served(CallResult.PROVIDER_FAILED, plan.routes().getFirst(), false);
        try {
            served = metrics.stage("provider", () -> proxy.call(plan, chat, mask, response));                   // 7. call, switch, stream
        } finally {                                                                                             // 8. always settle and report
            metrics.finished(served, false, System.nanoTime() - start);
            admission.settle(reservation, served.call().usage().total());
            usage.publish(event(requestId, startedAt, caller, request, chat, served, millisSince(start),
                    new Details(chat.model(), plan.reason(), served.switched(), mask.size(), false, 0, 0)));
        }
        cache.save(cacheKey, served.call(), served.route());                                                    // 9. remember a good answer
    }

    static int millisSince(long start) {
        return (int) ((System.nanoTime() - start) / 1_000_000);
    }

    private static UsageEvent event(UUID requestId, Instant startedAt, Caller caller, HttpServletRequest request,
                                    ChatRequest chat, Served served, int latencyMs, Details details) {
        CallResult call = served.call();
        return new UsageEvent(requestId, startedAt, caller.teamId(), caller.appId(), feature(request),
                served.route().provider(), served.route().upstreamModel(), call.status().name(), chat.stream(),
                call.usage().inputTokens(), call.usage().outputTokens(), call.usage().estimated(),
                latencyMs, call.firstTokenMs(), details);
    }

    /** Some tools ask for the model list before they start. */
    @GetMapping("/v1/models")
    public Map<String, Object> models(HttpServletRequest request) {
        apiKeys.authenticate(request.getHeader("Authorization"));
        List<Map<String, String>> list = router.names().stream()
                .map(name -> Map.of("id", name, "object", "model", "owned_by", "sentinel"))
                .toList();
        return Map.of("object", "list", "data", list);
    }

    static byte[] readBody(HttpServletRequest request, int maxBodyBytes) throws IOException {
        byte[] body = request.getInputStream().readNBytes(maxBodyBytes + 1);
        if (body.length > maxBodyBytes) {
            throw new GatewayException(413, "body_too_large", "The request is larger than " + maxBodyBytes + " bytes.");
        }
        return body;
    }

    /** Which feature of the app made this call. Only short, simple names, because it goes into reports. */
    static String feature(HttpServletRequest request) {
        String feature = request.getHeader("X-Sentinel-Feature");
        return feature != null && feature.matches("[a-zA-Z0-9_-]{1,50}") ? feature : "default";
    }
}

