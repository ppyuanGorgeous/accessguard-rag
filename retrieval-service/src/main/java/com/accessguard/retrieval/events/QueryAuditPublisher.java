package com.accessguard.retrieval.events;

import com.accessguard.events.QueryAuditEvent;
import com.accessguard.events.Topics;
import com.accessguard.retrieval.auth.AuthContext;
import com.accessguard.retrieval.search.ScoredChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class QueryAuditPublisher {

    private static final Logger log = LoggerFactory.getLogger(QueryAuditPublisher.class);

    private final KafkaTemplate<String, Object> kafkaTemplate;

    public QueryAuditPublisher(KafkaTemplate<String, Object> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public void publish(AuthContext context, List<UUID> principalSet, String question,
                        List<ScoredChunk> retrievedChunks, boolean answered) {
        List<UUID> documentIds = retrievedChunks.stream()
                .map(scored -> UUID.fromString(scored.chunk().documentId()))
                .distinct()
                .toList();
        QueryAuditEvent event = new QueryAuditEvent(
                context.principalId(), context.tenantId(), principalSet,
                question, documentIds, answered, Instant.now());
        kafkaTemplate.send(Topics.QUERY_AUDIT, context.principalId().toString(), event)
                .whenComplete((result, failure) -> {
                    if (failure != null) {
                        log.error("Failed to publish {} for principal {}",
                                Topics.QUERY_AUDIT, context.principalId(), failure);
                    }
                });
    }
}
