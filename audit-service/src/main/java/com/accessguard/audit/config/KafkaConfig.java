package com.accessguard.audit.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.util.backoff.FixedBackOff;

/**
 * No topic declarations here: audit-service consumes topics that
 * identity-service, permission-sync-service and retrieval-service already
 * declare as producers. It only needs its own consumer error handling.
 */
@Configuration
public class KafkaConfig {

    /**
     * No container-level retries: a poison message (e.g. a deserialization
     * error) is logged and skipped so the partition keeps moving. Audit
     * writes themselves don't have a retry story - a failed insert here is
     * a bug to fix, not a transient condition to back off from.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler() {
        return new DefaultErrorHandler(new FixedBackOff(0L, 0L));
    }
}
