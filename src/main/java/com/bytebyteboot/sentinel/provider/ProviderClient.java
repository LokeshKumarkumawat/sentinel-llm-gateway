package com.bytebyteboot.sentinel.provider;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import com.bytebyteboot.sentinel.routing.RoutingProperties;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.config.SentinelProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Sends one request to a provider. All our providers speak the OpenAI format. */
@Component
public class ProviderClient {

    private static final Logger log = LoggerFactory.getLogger(ProviderClient.class);

    /** One client for the whole app. It keeps connections open and reuses them. */
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    private final JsonMapper json;
    private final Duration wholeAnswerTimeout;
    private final RoutingProperties routing;

    public ProviderClient(JsonMapper json, SentinelProperties config, RoutingProperties routing) {
        this.json = json;
        this.wholeAnswerTimeout = config.providerTimeout();
        this.routing = routing;
    }

    /**
     * Normal call: returns when the whole answer is here. Stream: returns when the first byte is here.
     * Until then nothing went to the app, so another provider can still take over.
     */
    public InputStream open(ModelRoute route, String path, byte[] body, boolean stream) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(route.baseUrl() + path))
                .timeout(stream ? routing.streamStartTimeout() : wholeAnswerTimeout)
                .header("Content-Type", "application/json")
                .header("Accept", stream ? "text/event-stream" : "application/json")
                .header("Authorization", "Bearer " + route.apiKey())
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                throw failure(route, response);
            }
            if (!stream) {
                try (InputStream in = new StallGuard(response.body(), wholeAnswerTimeout)) {
                    return new ByteArrayInputStream(in.readAllBytes());
                }
            }
            InputStream in = new BufferedInputStream(new StallGuard(response.body(), routing.streamSilenceTimeout()));
            in.mark(1);
            if (in.read() < 0) {
                throw new IOException("The stream is empty");
            }
            in.reset();
            return in;
        } catch (HttpTimeoutException e) {
            throw new GatewayException(504, "provider_timeout", "The AI provider took too long to answer.");
        } catch (IOException e) {
            log.warn("Cannot reach provider {}: {}", route.provider(), e.toString());
            throw new GatewayException(502, "provider_unreachable", "Cannot reach the AI provider.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GatewayException(503, "shutting_down", "The gateway is stopping.");
        }
    }

    private GatewayException failure(ModelRoute route, HttpResponse<InputStream> response) throws IOException {
        String text;
        try (InputStream in = response.body()) {
            text = new String(in.readNBytes(4_000), StandardCharsets.UTF_8);
        }
        int status = response.statusCode();
        // Short on purpose: a provider can repeat parts of the prompt in its error text.
        log.warn("Provider {} answered {}: {}", route.provider(), status, text.substring(0, Math.min(200, text.length())));
        return switch (status) {
            // The app sent something the model does not accept. Tell the developer what it was.
            case 400, 422 -> new GatewayException(400, "provider_rejected_request", messageFrom(text));
            // Our key is wrong, not the app's key. Never say 401 here, or the app will blame its own key.
            case 401, 403 -> new GatewayException(502, "provider_auth", "The gateway's provider key was refused.");
            case 429 -> new GatewayException(429, "provider_rate_limited", "The AI provider is busy. Try again soon.", 5);
            default -> new GatewayException(502, "provider_error", "The AI provider failed with status " + status + ".");
        };
    }

    private String messageFrom(String text) {
        try {
            JsonNode error = json.readTree(text);
            if (error.isArray()) error = error.path(0);          // Gemini can wrap the error in a list
            return error.path("error").path("message").asString("The AI provider rejected the request.");
        } catch (JacksonException e) {
            return "The AI provider rejected the request.";
        }
    }
}

