package com.bytebyteboot.sentinel.usage;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;

@Configuration
public class KafkaConfig {

    public static final String USAGE = "sentinel.usage.v1";
    public static final String ALERTS = "sentinel.alerts.v1";
    public static final String DEAD = "sentinel.dead-letter.v1";

    @Bean
    NewTopic usageTopic() {
        return TopicBuilder.name(USAGE).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic alertsTopic() {
        return TopicBuilder.name(ALERTS).partitions(1).replicas(1).build();
    }

    @Bean
    NewTopic deadLetterTopic() {
        return TopicBuilder.name(DEAD).partitions(1).replicas(1).build();
    }

    /** Money events must not disappear. Spring Kafka's default is to give up after 10 tries and skip the event. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka) {
        var toDeadLetter = new DeadLetterPublishingRecoverer(kafka, (event, error) -> new TopicPartition(DEAD, 0));
        // Database down? Try again every 2 seconds, for as long as it takes.
        var handler = new DefaultErrorHandler(toDeadLetter, new FixedBackOff(2_000L, FixedBackOff.UNLIMITED_ATTEMPTS));
        // Broken JSON will never get better. Move it aside at once.
        handler.addNotRetryableExceptions(JacksonException.class);
        return handler;
    }
}

