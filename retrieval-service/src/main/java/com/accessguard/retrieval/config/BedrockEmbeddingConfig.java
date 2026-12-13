package com.accessguard.retrieval.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.bedrock.titan.BedrockTitanEmbeddingModel;
import org.springframework.ai.bedrock.titan.api.TitanEmbeddingBedrockApi;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;

import java.time.Duration;

/**
 * Same explicit wiring as chunking-embedding-service, same model: the query
 * embedding must come from the identical model that embedded the chunks.
 * Credentials resolve lazily from the default provider chain on first use.
 */
@Configuration
public class BedrockEmbeddingConfig {

    @Bean
    EmbeddingModel embeddingModel(EmbeddingProperties properties) {
        TitanEmbeddingBedrockApi api = new TitanEmbeddingBedrockApi(
                properties.model(),
                DefaultCredentialsProvider.create(),
                properties.region(),
                new ObjectMapper(),
                Duration.ofSeconds(30));
        return new BedrockTitanEmbeddingModel(api, ObservationRegistry.NOOP);
    }
}
