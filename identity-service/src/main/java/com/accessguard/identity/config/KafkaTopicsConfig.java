package com.accessguard.identity.config;

import com.accessguard.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Topics are declared here and created by KafkaAdmin at startup; the broker
 * runs with auto-topic-creation disabled so nothing exists by accident.
 */
@Configuration
public class KafkaTopicsConfig {

    /**
     * Keyed by document id so all permission changes to one document are
     * consumed in order - a grant and a revoke must never race each other.
     */
    @Bean
    NewTopic permissionChangedTopic() {
        return TopicBuilder.name(Topics.PERMISSION_CHANGED)
                .partitions(3)
                .replicas(1)
                .build();
    }
}
