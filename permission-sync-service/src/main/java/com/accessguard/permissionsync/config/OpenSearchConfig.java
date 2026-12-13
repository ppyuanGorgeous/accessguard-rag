package com.accessguard.permissionsync.config;

import org.apache.hc.core5.http.HttpHost;
import org.opensearch.client.json.jackson.JacksonJsonpMapper;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.transport.OpenSearchTransport;
import org.opensearch.client.transport.aws.AwsSdk2Transport;
import org.opensearch.client.transport.aws.AwsSdk2TransportOptions;
import org.opensearch.client.transport.httpclient5.ApacheHttpClient5TransportBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.http.async.SdkAsyncHttpClient;
import software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient;
import software.amazon.awssdk.regions.Region;

import java.net.URISyntaxException;

/**
 * NONE (default): plain, unauthenticated transport for local self-managed
 * OpenSearch (docker-compose) - matches the original behavior exactly, so
 * doing nothing keeps everything local. AWS_SIGV4: OpenSearch Serverless or
 * the managed OpenSearch Service, both of which require every request
 * SigV4-signed - there is no unauthenticated path. Both modes produce the
 * exact same OpenSearchClient facade, so every repository/service class in
 * this module is unchanged regardless of which one is active; only this bean
 * construction differs, driven by accessguard.opensearch.auth-mode.
 */
@Configuration
public class OpenSearchConfig {

    private static final Logger log = LoggerFactory.getLogger(OpenSearchConfig.class);

    @Bean
    OpenSearchClient openSearchClient(OpenSearchProperties properties) {
        OpenSearchTransport transport = switch (properties.authMode()) {
            case NONE -> plainTransport(properties);
            case AWS_SIGV4 -> awsSignedTransport(properties);
        };
        return new OpenSearchClient(transport);
    }

    private OpenSearchTransport plainTransport(OpenSearchProperties properties) {
        try {
            return ApacheHttpClient5TransportBuilder
                    .builder(HttpHost.create(properties.endpoint()))
                    .setMapper(new JacksonJsonpMapper())
                    .build();
        } catch (URISyntaxException e) {
            throw new IllegalStateException(
                    "Invalid accessguard.opensearch.endpoint: " + properties.endpoint(), e);
        }
    }

    /**
     * Credentials come from the AWS SDK's default provider chain (IAM role
     * in AWS, environment/profile locally) - never hardcoded. The chain is
     * only ever consulted when this branch runs, so local (NONE) startup has
     * zero AWS SDK involvement and can't accidentally depend on AWS
     * credentials being present.
     */
    private OpenSearchTransport awsSignedTransport(OpenSearchProperties properties) {
        if (properties.awsRegion() == null || properties.awsRegion().isBlank()) {
            throw new IllegalStateException(
                    "accessguard.opensearch.aws-region is required when auth-mode is AWS_SIGV4");
        }
        String host;
        try {
            host = HttpHost.create(properties.endpoint()).getHostName();
        } catch (URISyntaxException e) {
            throw new IllegalStateException(
                    "Invalid accessguard.opensearch.endpoint: " + properties.endpoint(), e);
        }
        log.warn("Connecting to OpenSearch via AWS_SIGV4-signed requests to {} (region {}, service {}) - "
                        + "this targets a REAL AWS resource, not local Docker Compose",
                properties.endpoint(), properties.awsRegion(), properties.awsService());

        SdkAsyncHttpClient httpClient = NettyNioAsyncHttpClient.builder().build();
        return new AwsSdk2Transport(
                httpClient,
                host,
                properties.awsService(),
                Region.of(properties.awsRegion()),
                AwsSdk2TransportOptions.builder().build());
    }
}
