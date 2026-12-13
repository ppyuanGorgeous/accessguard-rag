package com.accessguard.ingestion.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;

/**
 * @param endpoint when set (LocalStack), the client uses it with path-style
 *                 addressing and dummy credentials; when null, the real AWS
 *                 endpoint and default credentials chain apply
 */
@ConfigurationProperties(prefix = "accessguard.s3")
public record S3Properties(String bucket, String region, URI endpoint) {
}
