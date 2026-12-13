package com.accessguard.permissionsync;

import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.testcontainers.OpensearchContainer;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Real Postgres, Kafka and OpenSearch, same versions as docker-compose.
 * The runner stands in for what other services provide in the real stack:
 * identity-service's and ingestion-service's Flyway schemas (kept in sync
 * with their migrations) and chunking-embedding-service's document-chunks
 * index (ACL-relevant fields only - update_by_query never touches
 * embeddings, so the knn_vector field is irrelevant to these tests).
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgresContainer() {
        return new PostgreSQLContainer<>("postgres:16-alpine");
    }

    @Bean
    @ServiceConnection
    KafkaContainer kafkaContainer() {
        return new KafkaContainer("apache/kafka:3.9.1");
    }

    @Bean
    OpensearchContainer<?> opensearchContainer() {
        return new OpensearchContainer<>(DockerImageName.parse("opensearchproject/opensearch:2.19.1"));
    }

    @Bean
    DynamicPropertyRegistrar containerProperties(OpensearchContainer<?> opensearch) {
        return registry ->
                registry.add("accessguard.opensearch.endpoint", opensearch::getHttpHostAddress);
    }

    @Bean
    ApplicationRunner testEnvironmentInitializer(JdbcTemplate jdbcTemplate, OpenSearchClient openSearchClient) {
        return args -> {
            jdbcTemplate.execute("CREATE SCHEMA IF NOT EXISTS identity");
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS identity.tenants (
                        id         uuid PRIMARY KEY,
                        name       text        NOT NULL,
                        created_at timestamptz NOT NULL
                    )
                    """);
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS identity.principals (
                        id           uuid PRIMARY KEY,
                        tenant_id    uuid NOT NULL REFERENCES identity.tenants (id),
                        type         text NOT NULL CHECK (type IN ('USER', 'GROUP')),
                        external_id  text NOT NULL,
                        display_name text NOT NULL
                    )
                    """);
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS identity.document_permissions (
                        id           uuid PRIMARY KEY,
                        document_id  uuid NOT NULL,
                        principal_id uuid NOT NULL REFERENCES identity.principals (id) ON DELETE CASCADE,
                        access_level text NOT NULL CHECK (access_level IN ('READ', 'DENY')),
                        granted_at   timestamptz NOT NULL,
                        CONSTRAINT uq_document_permissions_doc_principal UNIQUE (document_id, principal_id)
                    )
                    """);
            jdbcTemplate.execute("CREATE SCHEMA IF NOT EXISTS documents");
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS documents.documents (
                        id                 uuid PRIMARY KEY,
                        tenant_id          uuid NOT NULL,
                        owner_principal_id uuid NOT NULL,
                        s3_key             text NOT NULL,
                        title              text NOT NULL,
                        status             text NOT NULL,
                        failure_reason     text,
                        created_at         timestamptz NOT NULL,
                        updated_at         timestamptz NOT NULL
                    )
                    """);

            if (!openSearchClient.indices().exists(b -> b.index("document-chunks")).value()) {
                openSearchClient.indices().create(c -> c
                        .index("document-chunks")
                        .mappings(m -> m
                                .properties("chunk_id", p -> p.keyword(k -> k))
                                .properties("document_id", p -> p.keyword(k -> k))
                                .properties("tenant_id", p -> p.keyword(k -> k))
                                .properties("text", p -> p.text(t -> t))
                                .properties("allowed_principal_ids", p -> p.keyword(k -> k))
                                .properties("denied_principal_ids", p -> p.keyword(k -> k))
                                .properties("chunk_index", p -> p.integer(i -> i))));
            }
        };
    }
}
