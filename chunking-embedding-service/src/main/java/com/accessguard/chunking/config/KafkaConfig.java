package com.accessguard.chunking.config;

import com.accessguard.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KafkaConfig {

    /** Producer of document.embedded declares it, mirroring ingestion-service. */
    @Bean
    NewTopic documentEmbeddedTopic() {
        return TopicBuilder.name(Topics.DOCUMENT_EMBEDDED)
                .partitions(3)
                .replicas(1)
                .build();
    }

    /**
     * No container-level retries: the processing pipeline handles its own
     * failures by marking the document FAILED, so anything reaching this
     * handler (e.g. a deserialization error) is logged and skipped to keep
     * the partition moving. DLQ handling is Week 5 scope.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler() {
        return new DefaultErrorHandler(new FixedBackOff(0L, 0L));
    }
}
