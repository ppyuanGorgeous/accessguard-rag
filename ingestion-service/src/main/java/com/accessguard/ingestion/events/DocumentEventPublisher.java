package com.accessguard.ingestion.events;

import com.accessguard.events.DocumentUploadedEvent;
import com.accessguard.events.Topics;
import com.accessguard.ingestion.domain.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class DocumentEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(DocumentEventPublisher.class);

    private final KafkaTemplate<String, Object> kafkaTemplate;

    public DocumentEventPublisher(KafkaTemplate<String, Object> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public void publishUploaded(Document document, String contentType) {
        DocumentUploadedEvent event = new DocumentUploadedEvent(
                document.getId(),
                document.getTenantId(),
                document.getOwnerPrincipalId(),
                document.getS3Key(),
                document.getTitle(),
                contentType,
                Instant.now());
        kafkaTemplate.send(Topics.DOCUMENT_UPLOADED, document.getId().toString(), event)
                .whenComplete((result, failure) -> {
                    if (failure != null) {
                        // Document stays UPLOADED; Week 5's reconciliation job re-drives these.
                        log.error("Failed to publish {} for document {}",
                                Topics.DOCUMENT_UPLOADED, document.getId(), failure);
                    } else {
                        log.info("Published {} for document {} partition={} offset={}",
                                Topics.DOCUMENT_UPLOADED, document.getId(),
                                result.getRecordMetadata().partition(),
                                result.getRecordMetadata().offset());
                    }
                });
    }
}
