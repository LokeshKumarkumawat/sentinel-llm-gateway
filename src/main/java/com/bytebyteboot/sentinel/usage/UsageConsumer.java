package com.bytebyteboot.sentinel.usage;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Moves events from Kafka to PostgreSQL. Can run in its own pods later: set sentinel.worker.enabled=false on the API pods. */
@Component
@ConditionalOnProperty(name = "sentinel.worker.enabled", havingValue = "true", matchIfMissing = true)
public class UsageConsumer {

    private final UsageStore store;
    private final JsonMapper json;

    public UsageConsumer(UsageStore store, JsonMapper json) {
        this.store = store;
        this.json = json;
    }

    @KafkaListener(topics = KafkaConfig.USAGE, groupId = "sentinel-usage-writer", concurrency = "3")
    public void onUsage(String event) {
        store.save(json.readValue(event, UsageEvent.class));
    }

    @KafkaListener(topics = KafkaConfig.ALERTS, groupId = "sentinel-alert-writer")
    public void onAlert(String alert) {
        store.save(json.readValue(alert, BudgetAlert.class));
    }
}

