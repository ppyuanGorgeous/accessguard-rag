package com.accessguard.retrieval.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * MUST match chunking-embedding-service's model exactly (same property
 * convention, same defaults): query vectors and chunk vectors have to live in
 * the same embedding space or k-NN similarity is meaningless.
 */
@ConfigurationProperties(prefix = "accessguard.embedding")
public record EmbeddingProperties(
        @DefaultValue("amazon.titan-embed-text-v2:0") String model,
        @DefaultValue("us-east-1") String region) {
}
