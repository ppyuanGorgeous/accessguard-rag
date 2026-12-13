package com.accessguard.chunking.config;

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
 * Explicit bean instead of the Spring AI starter: the wiring (model id,
 * region, credentials source) stays visible, and tests can substitute a
 * deterministic EmbeddingModel without fighting auto-configuration.
 *
 * Credentials resolve lazily from the default provider chain (env vars,
 * profile, instance role) on the first embed call - startup needs none.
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
