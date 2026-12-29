package com.bytebyteboot.sentinel.api;

import com.bytebyteboot.sentinel.admission.AdmissionService;
import com.bytebyteboot.sentinel.admission.Reservation;
import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.auth.ApiKeyService;
import com.bytebyteboot.sentinel.auth.Caller;
import com.bytebyteboot.sentinel.config.SentinelProperties;
import com.bytebyteboot.sentinel.privacy.PiiMasker;
import com.bytebyteboot.sentinel.provider.FailoverClient;
import com.bytebyteboot.sentinel.provider.ModelCatalog;
import com.bytebyteboot.sentinel.provider.ModelRoute;
import com.bytebyteboot.sentinel.usage.TokenCounter;
import com.bytebyteboot.sentinel.usage.Usage;
import com.bytebyteboot.sentinel.usage.UsageEvent;
import com.bytebyteboot.sentinel.usage.UsageEvent.Details;
import com.bytebyteboot.sentinel.usage.UsagePublisher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Embeddings for RAG apps, with the same keys, budgets, masking and bills as chat.
 */
@RestController
public class EmbeddingsController {

    private final ApiKeyService apiKeys;
    private final ModelCatalog models;
    private final PiiMasker masker;
    private final AdmissionService admission;
    private final FailoverClient providers;
    private final UsagePublisher usage;
    private final JsonMapper json;
    private final int maxBodyBytes;

    public EmbeddingsController(ApiKeyService apiKeys, ModelCatalog models, PiiMasker masker, AdmissionService admission,
                                FailoverClient providers, UsagePublisher usage, JsonMapper json, SentinelProperties config) {
        this.apiKeys = apiKeys;
        this.models = models;
        this.masker = masker;
        this.admission = admission;
        this.providers = providers;
        this.usage = usage;
        this.json = json;
        this.maxBodyBytes = config.maxBodyBytes();
    }

    @PostMapping("/v1/embeddings")
    public void embed(HttpServletRequest request, HttpServletResponse response) throws IOException {
        UUID requestId = UUID.randomUUID();
        response.setHeader("X-Request-Id", requestId.toString());
        Caller caller = apiKeys.authenticate(request.getHeader("Authorization"));
        ObjectNode body = parse(GatewayController.readBody(request, maxBodyBytes));
        String model = body.path("model").asString("");
        ModelRoute route = models.route(model);
        int masked = caller.maskPii() ? masker.mask(body).size() : 0;
        int estimate = TokenCounter.estimate(body.path("input").toString());
        Reservation reservation = admission.admit(caller, requestId, estimate);

        Instant startedAt = Instant.now();
        long start = System.nanoTime();
        Usage used = Usage.NONE;
        String status = "PROVIDER_ERROR";
        try {
            body.put("model", route.upstreamModel());
            // One provider only, no fallback: two models make different numbers, and mixing them breaks every search.
            byte[] answer = providers.open(List.of(route), "/embeddings", r -> json.writeValueAsBytes(body), false)
                    .body().readAllBytes();
            int real = json.readTree(answer).path("usage").path("prompt_tokens").asInt(0);
            used = real > 0 ? new Usage(real, 0, false) : new Usage(estimate, 0, true);
            status = "OK";
            response.setContentType("application/json;charset=UTF-8");
            response.getOutputStream().write(answer);
            response.flushBuffer();
        } finally {
            admission.settle(reservation, used.total());
            usage.publish(new UsageEvent(requestId, startedAt, caller.teamId(), caller.appId(),
                    GatewayController.feature(request), route.provider(), route.upstreamModel(), status, false,
                    used.inputTokens(), 0, used.estimated(), GatewayController.millisSince(start), null,
                    new Details(model, "asked", false, masked, false, 0, 0)));
        }
    }

    private ObjectNode parse(byte[] bytes) {
        try {
            if (json.readTree(bytes) instanceof ObjectNode body && body.has("input")) {
                return body;
            }
        } catch (JacksonException e) {
            // the same answer as below
        }
        throw new GatewayException(400, "invalid_request", "Send JSON with the fields 'model' and 'input'.");
    }
}

