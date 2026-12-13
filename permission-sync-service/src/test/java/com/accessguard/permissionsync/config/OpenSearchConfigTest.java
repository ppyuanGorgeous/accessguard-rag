package com.accessguard.permissionsync.config;

import org.junit.jupiter.api.Test;
import org.opensearch.client.opensearch.OpenSearchClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Confirms both transports wire and construct without error. The AWS_SIGV4
 * case needs neither real AWS credentials nor network access: credential
 * resolution and the actual signed HTTP request only happen lazily, on the
 * first real call - constructing the client here never reaches the network.
 */
class OpenSearchConfigTest {

    private final OpenSearchConfig config = new OpenSearchConfig();

    @Test
    void buildsPlainClientWhenAuthModeIsNone() {
        OpenSearchProperties properties = new OpenSearchProperties(
                "http://localhost:9200", "document-chunks", OpenSearchProperties.AuthMode.NONE, null, "aoss");

        OpenSearchClient client = config.openSearchClient(properties);

        assertThat(client).isNotNull();
    }

    @Test
    void buildsAwsSignedClientWhenAuthModeIsSigv4() {
        OpenSearchProperties properties = new OpenSearchProperties(
                "https://fake-collection.us-east-1.aoss.amazonaws.com", "document-chunks",
                OpenSearchProperties.AuthMode.AWS_SIGV4, "us-east-1", "aoss");

        OpenSearchClient client = config.openSearchClient(properties);

        assertThat(client).isNotNull();
    }

    @Test
    void requiresAwsRegionWhenAuthModeIsSigv4() {
        OpenSearchProperties properties = new OpenSearchProperties(
                "https://fake-collection.us-east-1.aoss.amazonaws.com", "document-chunks",
                OpenSearchProperties.AuthMode.AWS_SIGV4, null, "aoss");

        assertThatThrownBy(() -> config.openSearchClient(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("aws-region");
    }
}
