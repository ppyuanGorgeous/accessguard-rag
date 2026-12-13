package com.accessguard.chunking.events;

import com.accessguard.events.DocumentEmbeddedEvent;
import com.accessguard.events.DocumentUploadedEvent;
import com.accessguard.events.Topics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class DocumentEmbeddedPublisher {

    private static final Logger log = LoggerFactory.getLogger(DocumentEmbeddedPublisher.class);

    private final KafkaTemplate<String, Object> kafkaTemplate;

    public DocumentEmbeddedPublisher(KafkaTemplate<String, Object> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public void publish(DocumentUploadedEvent source, int chunkCount) {
        DocumentEmbeddedEvent event = new DocumentEmbeddedEvent(
                source.documentId(),
                source.tenantId(),
                chunkCount,
                Instant.now());
        kafkaTemplate.send(Topics.DOCUMENT_EMBEDDED, source.documentId().toString(), event)
                .whenComplete((result, failure) -> {
                    if (failure != null) {
                        // Status is already EMBEDDED and chunks are queryable;
                        // only the notification is lost. Logged, not fatal.
                        log.error("Failed to publish {} for document {}",
                                Topics.DOCUMENT_EMBEDDED, source.documentId(), failure);
                    }
                });
    }
}
