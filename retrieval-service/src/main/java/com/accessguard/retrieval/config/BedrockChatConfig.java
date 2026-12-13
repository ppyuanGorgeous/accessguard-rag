package com.accessguard.retrieval.config;

import org.springframework.ai.bedrock.converse.BedrockChatOptions;
import org.springframework.ai.bedrock.converse.BedrockProxyChatModel;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;

/**
 * Explicit bean instead of the Spring AI starter's auto-configuration: the
 * model id and region stay visible in code, and tests substitute a mock
 * ChatModel cleanly. Credentials resolve lazily from the default provider
 * chain on first use - same posture as the Bedrock embedding beans in
 * chunking-embedding-service.
 */
@Configuration
public class BedrockChatConfig {

    @Bean
    ChatModel chatModel(GenerationProperties properties) {
        return BedrockProxyChatModel.builder()
                .credentialsProvider(DefaultCredentialsProvider.create())
                .region(Region.of(properties.region()))
                .defaultOptions(BedrockChatOptions.builder()
                        .model(properties.model())
                        .build())
                .build();
    }

    @Bean
    ChatClient chatClient(ChatModel chatModel) {
        return ChatClient.builder(chatModel).build();
    }
}
