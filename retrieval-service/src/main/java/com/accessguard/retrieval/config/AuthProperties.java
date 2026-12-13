package com.accessguard.retrieval.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param secret HS256 key shared with identity-service (the dev token issuer). */
@ConfigurationProperties(prefix = "accessguard.auth")
public record AuthProperties(String secret) {
}
