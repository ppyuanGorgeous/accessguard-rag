package com.accessguard.retrieval.config;

import com.accessguard.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaConfig {

    /** Keyed by principal id per the topic table - all of one user's query history stays ordered. */
    @Bean
    NewTopic queryAuditTopic() {
        return TopicBuilder.name(Topics.QUERY_AUDIT)
                .partitions(3)
                .replicas(1)
                .build();
    }
}
