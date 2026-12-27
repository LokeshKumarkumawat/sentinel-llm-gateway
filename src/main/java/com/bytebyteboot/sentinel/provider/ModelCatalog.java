package com.bytebyteboot.sentinel.provider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.config.SentinelProperties;
import org.springframework.stereotype.Component;

@Component
public class ModelCatalog {

    private final Map<String, ModelRoute> routes = new LinkedHashMap<>();

    public ModelCatalog(SentinelProperties config) {
        for (SentinelProperties.Model model : config.models()) {
            SentinelProperties.Provider provider = config.providers().get(model.provider());
            if (provider == null) {
                throw new IllegalStateException("Model " + model.name() + " uses unknown provider " + model.provider());
            }
            // No key in .env means this provider is switched off.
            if (provider.apiKey() != null && !provider.apiKey().isBlank()) {
                routes.put(model.name(),
                        new ModelRoute(model.provider(), provider.baseUrl(), provider.apiKey(), model.upstreamModel()));
            }
        }
    }

    public ModelRoute route(String model) {
        ModelRoute route = routes.get(model);
        if (route == null) {
            throw new GatewayException(404, "model_not_found", "Unknown model '" + model + "'. Available: " + names());
        }
        return route;
    }

    public List<String> names() {
        return List.copyOf(routes.keySet());
    }
}


