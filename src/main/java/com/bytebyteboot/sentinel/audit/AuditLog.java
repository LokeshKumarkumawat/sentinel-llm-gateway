package com.bytebyteboot.sentinel.audit;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** The way into the audit log. Like the bills, it goes through Kafka, so it never makes an AI call slow. */
@Component
public class AuditLog {

    static final String TOPIC = "sentinel.audit.v1";
    private static final Logger log = LoggerFactory.getLogger(AuditLog.class);

    private final KafkaTemplate<String, String> kafka;
    private final AuditStore store;
    private final JsonMapper json;

    public AuditLog(KafkaTemplate<String, String> kafka, AuditStore store, JsonMapper json) {
        this.kafka = kafka;
        this.store = store;
        this.json = json;
    }

    public void record(String actor, String action, String detail) {
        // Postgres keeps microseconds, Java has nanoseconds. Cut to milliseconds, or the hash would not match later.
        AuditEvent event = new AuditEvent(UUID.randomUUID(), Instant.now().truncatedTo(ChronoUnit.MILLIS), actor, action, detail);
        try {
            kafka.send(TOPIC, "audit", json.writeValueAsString(event)).whenComplete((ok, error) -> {
                if (error != null) Thread.startVirtualThread(() -> saveDirectly(event, error));
            });
        } catch (RuntimeException error) {
            saveDirectly(event, error);
        }
    }

    private void saveDirectly(AuditEvent event, Throwable error) {
        log.error("Kafka did not take the audit event ({}). Writing it to the database.", error.toString());
        try {
            store.append(event);
        } catch (RuntimeException e) {
            log.error("AUDIT EVENT NOT SAVED: {}", event, e);
        }
    }

    @Configuration
    static class Topic {
        /** One partition on purpose: a chain needs one fixed order. */
        @Bean
        NewTopic auditTopic() {
            return TopicBuilder.name(TOPIC).partitions(1).replicas(1).build();
        }
    }

    @Component
    @ConditionalOnProperty(name = "sentinel.worker.enabled", havingValue = "true", matchIfMissing = true)
    public static class Writer {
        private final AuditStore store;
        private final JsonMapper json;

        public Writer(AuditStore store, JsonMapper json) {
            this.store = store;
            this.json = json;
        }

        @KafkaListener(topics = TOPIC, groupId = "sentinel-audit-writer")
        public void onAudit(String event) {
            store.append(json.readValue(event, AuditEvent.class));
        }
    }
}
