package com.accessguard.chunking.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "accessguard.embedding")
public record EmbeddingProperties(
        @DefaultValue("amazon.titan-embed-text-v2:0") String model,
        @DefaultValue("us-east-1") String region) {
}
