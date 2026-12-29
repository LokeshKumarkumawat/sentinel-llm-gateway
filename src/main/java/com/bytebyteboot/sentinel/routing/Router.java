package com.bytebyteboot.sentinel.routing;

import com.bytebyteboot.sentinel.api.ChatRequest;
import com.bytebyteboot.sentinel.provider.ModelCatalog;
import com.bytebyteboot.sentinel.provider.ModelRoute;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Turns a model name into a plan: the best model first, then the ones that can take over. */
@Component
public class Router {

    private final ModelCatalog models;
    private final DifficultyScorer scorer;
    private final Map<String, List<String>> fallbacks;
    private final Map<String, RoutingProperties.SmartModel> smart = new LinkedHashMap<>();

    public Router(ModelCatalog models, DifficultyScorer scorer, RoutingProperties config) {
        this.models = models;
        this.scorer = scorer;
        this.fallbacks = config.fallbacks() == null ? Map.of() : config.fallbacks();
        if (config.smart() != null) {
            config.smart().forEach(s -> smart.put(s.name(), s));
        }
    }

    public Plan plan(ChatRequest chat) {
        String name = chat.model();
        String reason = "asked";
        RoutingProperties.SmartModel choice = smart.get(name);
        if (choice != null) {
            DifficultyScorer.Difficulty difficulty = scorer.score(chat);
            name = difficulty.hard() ? choice.hard() : choice.easy();
            reason = difficulty.reason();
        }
        List<ModelRoute> routes = new ArrayList<>();
        routes.add(models.route(name));                                    // unknown name: 404
        for (String fallback : fallbacks.getOrDefault(name, List.of())) {
            if (models.names().contains(fallback)) {                       // a provider without a key is switched off
                routes.add(models.route(fallback));
            }
        }
        return new Plan(List.copyOf(routes), reason);
    }

    public List<String> names() {
        List<String> names = new ArrayList<>(models.names());
        smart.values().stream()
                .filter(s -> names.contains(s.easy()) && names.contains(s.hard()))
                .map(RoutingProperties.SmartModel::name)
                .toList()
                .forEach(names::add);
        return names;
    }
}
