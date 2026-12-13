package com.accessguard.chunking.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Sizes are in characters; see the module README for the token rationale. */
@ConfigurationProperties(prefix = "accessguard.chunking")
public record ChunkingProperties(
        @DefaultValue("2000") int size,
        @DefaultValue("200") int overlap) {
}
