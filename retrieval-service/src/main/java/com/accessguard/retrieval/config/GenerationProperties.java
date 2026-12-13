package com.accessguard.retrieval.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param model region-appropriate Bedrock model id. Newer Claude models are
 *              typically INFERENCE_PROFILE-only on Bedrock (no direct
 *              on-demand invoke) - use the profile id (e.g.
 *              "global.anthropic.claude-sonnet-5"), not the bare model id.
 */
@ConfigurationProperties(prefix = "accessguard.generation")
public record GenerationProperties(
        @DefaultValue("global.anthropic.claude-sonnet-5") String model,
        @DefaultValue("us-east-1") String region) {
}
