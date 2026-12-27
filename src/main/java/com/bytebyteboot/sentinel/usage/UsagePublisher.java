package com.bytebyteboot.sentinel.usage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Sends events to Kafka. If Kafka is down, it writes to the database instead, so no bill is lost. */
@Component
public class UsagePublisher {

    private static final Logger log = LoggerFactory.getLogger(UsagePublisher.class);

    private final KafkaTemplate<String, String> kafka;
    private final UsageStore store;
    private final JsonMapper json;

    public UsagePublisher(KafkaTemplate<String, String> kafka, UsageStore store, JsonMapper json) {
        this.kafka = kafka;
        this.store = store;
        this.json = json;
    }

    public void publish(UsageEvent event) {
        // The key is the team, so all events of one team stay in order.
        send(KafkaConfig.USAGE, "t" + event.teamId(), json.writeValueAsString(event), () -> store.save(event));
    }

    public void publish(BudgetAlert alert) {
        log.warn("BUDGET 80%: {} {} used {} of {} tokens in {}",
                alert.scope(), alert.scopeId(), alert.usedTokens(), alert.limitTokens(), alert.month());
        send(KafkaConfig.ALERTS, alert.scope() + alert.scopeId(), json.writeValueAsString(alert), () -> store.save(alert));
    }

    private void send(String topic, String key, String value, Runnable saveDirectly) {
        try {
            kafka.send(topic, key, value).whenComplete((ok, error) -> {
                if (error != null) {
                    // This runs on Kafka's own thread. A database call would block it, so move to a virtual thread.
                    Thread.startVirtualThread(() -> fallback(value, saveDirectly, error));
                }
            });
        } catch (RuntimeException error) {
            fallback(value, saveDirectly, error);
        }
    }

    private void fallback(String value, Runnable saveDirectly, Throwable error) {
        log.error("Kafka did not take the event ({}). Writing it to the database.", error.toString());
        try {
            // Kafka may still have received it. Then it is saved twice, and the primary key ignores the second one.
            saveDirectly.run();
        } catch (RuntimeException e) {
            log.error("EVENT NOT SAVED, add it by hand: {}", value, e);
        }
    }
}

