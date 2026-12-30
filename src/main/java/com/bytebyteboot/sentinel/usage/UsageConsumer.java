package com.bytebyteboot.sentinel.usage;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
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

    /** Gets everything that is waiting, up to 500 events, and saves it with one commit. */
    @KafkaListener(topics = KafkaConfig.USAGE, groupId = "sentinel-usage-writer", concurrency = "3", batch = "true")
    public void onUsage(List<String> batch) {
        List<UsageEvent> events = new ArrayList<>(batch.size());
        for (String event : batch) {
            try {
                events.add(json.readValue(event, UsageEvent.class));
            } catch (JacksonException e) {
                store.saveAll(events);          // first the good ones before it, because Kafka will not send them again
                // This tells Spring Kafka which event is broken. It goes to the dead-letter topic, and the rest comes back.
                throw new BatchListenerFailedException("Not a usage event", e, events.size());
            }
        }
        store.saveAll(events);
    }

    @KafkaListener(topics = KafkaConfig.ALERTS, groupId = "sentinel-alert-writer")
    public void onAlert(String alert) {
        store.save(json.readValue(alert, BudgetAlert.class));
    }
}


