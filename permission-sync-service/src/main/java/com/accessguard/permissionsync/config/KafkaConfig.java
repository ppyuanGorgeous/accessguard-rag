package com.accessguard.permissionsync.config;

import com.accessguard.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KafkaConfig {

    @Bean
    NewTopic permissionSyncCompletedTopic() {
        return TopicBuilder.name(Topics.PERMISSION_SYNC_COMPLETED)
                .partitions(3)
                .replicas(1)
                .build();
    }

    @Bean
    NewTopic permissionSyncDlqTopic() {
        return TopicBuilder.name(Topics.PERMISSION_SYNC_DLQ)
                .partitions(3)
                .replicas(1)
                .build();
    }

    /** Produced by the reconciliation job; consumed by Audit Service into DRIFT_DETECTED rows. */
    @Bean
    NewTopic permissionReconciliationDriftTopic() {
        return TopicBuilder.name(Topics.PERMISSION_RECONCILIATION_DRIFT)
                .partitions(3)
                .replicas(1)
                .build();
    }

    /**
     * No container-level retries: the sync pipeline owns its retry-then-DLQ
     * handling, so anything reaching this handler (e.g. a deserialization
     * error) is logged and skipped to keep the partition moving.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler() {
        return new DefaultErrorHandler(new FixedBackOff(0L, 0L));
    }
}
