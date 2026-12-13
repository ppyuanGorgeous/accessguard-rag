package com.accessguard.ingestion.config;

import com.accessguard.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicsConfig {

    /**
     * Keyed by document id, so all events for one document stay on one
     * partition and are consumed in order even with multiple partitions.
     */
    @Bean
    NewTopic documentUploadedTopic() {
        return TopicBuilder.name(Topics.DOCUMENT_UPLOADED)
                .partitions(3)
                .replicas(1)
                .build();
    }
}
