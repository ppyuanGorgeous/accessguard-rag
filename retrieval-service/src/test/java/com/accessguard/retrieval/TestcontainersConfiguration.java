package com.accessguard.retrieval;

import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.testcontainers.OpensearchContainer;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Real Postgres, Kafka and OpenSearch, same versions as docker-compose. The
 * runner mirrors what other services provide in the real stack: identity's
 * Flyway schema and chunking's document-chunks index (full k-NN mapping -
 * these tests exercise the real knn query). Only Bedrock is stubbed.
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
    @Primary
    EmbeddingModel stubEmbeddingModel() {
        return new StubEmbeddingModel();
    }

    /** Never calls real Bedrock Claude in the automated suite. */
    @Bean
    @Primary
    ChatModel stubChatModel() {
        return new StubChatModel();
    }

    @Bean
    ApplicationRunner testEnvironmentInitializer(JdbcTemplate jdbcTemplate, OpenSearchClient openSearchClient) {
        return args -> {
            if (!openSearchClient.indices().exists(b -> b.index("document-chunks")).value()) {
                openSearchClient.indices().create(c -> c
                        .index("document-chunks")
                        .settings(s -> s.knn(true))
                        .mappings(m -> m
                                .properties("chunk_id", p -> p.keyword(k -> k))
                                .properties("document_id", p -> p.keyword(k -> k))
                                .properties("tenant_id", p -> p.keyword(k -> k))
                                .properties("text", p -> p.text(t -> t))
                                .properties("embedding", p -> p.knnVector(k -> k
                                        .dimension(StubEmbeddingModel.DIMENSION)
                                        .method(method -> method
                                                .name("hnsw")
                                                .spaceType("cosinesimil")
                                                .engine("lucene"))))
                                .properties("allowed_principal_ids", p -> p.keyword(k -> k))
                                .properties("denied_principal_ids", p -> p.keyword(k -> k))
                                .properties("source_doc_title", p -> p.text(t -> t))
                                .properties("chunk_index", p -> p.integer(i -> i))));
            }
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
                    CREATE TABLE IF NOT EXISTS identity.group_memberships (
                        group_id  uuid NOT NULL REFERENCES identity.principals (id) ON DELETE CASCADE,
                        member_id uuid NOT NULL REFERENCES identity.principals (id) ON DELETE CASCADE,
                        PRIMARY KEY (group_id, member_id)
                    )
                    """);
        };
    }
}
