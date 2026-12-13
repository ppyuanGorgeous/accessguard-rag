package com.accessguard.chunking.events;

import com.accessguard.chunking.pipeline.DocumentProcessingService;
import com.accessguard.events.DocumentUploadedEvent;
import com.accessguard.events.Topics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class DocumentUploadedListener {

    private static final Logger log = LoggerFactory.getLogger(DocumentUploadedListener.class);

    private final DocumentProcessingService processingService;

    public DocumentUploadedListener(DocumentProcessingService processingService) {
        this.processingService = processingService;
    }

    @KafkaListener(topics = Topics.DOCUMENT_UPLOADED)
    public void onDocumentUploaded(DocumentUploadedEvent event) {
        log.info("Received {} for document {}", Topics.DOCUMENT_UPLOADED, event.documentId());
        processingService.process(event);
    }
}
