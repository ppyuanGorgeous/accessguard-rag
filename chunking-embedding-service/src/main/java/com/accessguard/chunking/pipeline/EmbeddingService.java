package com.accessguard.chunking.pipeline;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Wraps the Spring AI EmbeddingModel with bounded retries: Bedrock throttling
 * is expected under load, so each chunk gets 3 attempts with exponential
 * backoff before the document fails. Full DLQ handling is Week 5 scope.
 */
@Service
public class EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingService.class);

    private final EmbeddingModel embeddingModel;
    private final RetryTemplate retryTemplate = RetryTemplate.builder()
            .maxAttempts(3)
            .exponentialBackoff(Duration.ofSeconds(1), 2.0, Duration.ofSeconds(8))
            .build();

    public EmbeddingService(EmbeddingModel embeddingModel) {
        this.embeddingModel = embeddingModel;
    }

    /** Titan v2 embeds one input per request, so chunks are embedded serially. */
    public List<float[]> embedAll(List<String> chunks) {
        List<float[]> embeddings = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            String chunk = chunks.get(i);
            int index = i;
            embeddings.add(retryTemplate.execute(context -> {
                if (context.getRetryCount() > 0) {
                    log.warn("Retrying embedding for chunk {} (attempt {})", index, context.getRetryCount() + 1);
                }
                return embeddingModel.embed(chunk);
            }));
        }
        return embeddings;
    }
}
