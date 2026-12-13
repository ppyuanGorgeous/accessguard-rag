package com.accessguard.identity.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param secret HS256 signing key shared with services that validate the
 *               tokens (retrieval-service). Must be at least 32 bytes.
 */
@ConfigurationProperties(prefix = "accessguard.auth")
public record AuthProperties(
        String secret,
        @DefaultValue("PT1H") Duration tokenTtl) {
}
