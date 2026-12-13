package com.accessguard.chunking;

import com.accessguard.chunking.config.S3Properties;
import org.opensearch.testcontainers.OpensearchContainer;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;

import org.springframework.ai.embedding.EmbeddingModel;

/**
 * Real Postgres, Kafka, LocalStack S3 and OpenSearch for tests, same versions
 * as docker-compose. Only Bedrock is replaced: tests must not depend on AWS
 * credentials, quotas or cost, so the EmbeddingModel is a deterministic stub.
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
    LocalStackContainer localStackContainer() {
        return new LocalStackContainer(DockerImageName.parse("localstack/localstack:4"))
                .withServices(LocalStackContainer.Service.S3);
    }

    @Bean
    OpensearchContainer<?> opensearchContainer() {
        return new OpensearchContainer<>(DockerImageName.parse("opensearchproject/opensearch:2.19.1"));
    }

    @Bean
    DynamicPropertyRegistrar containerProperties(LocalStackContainer localstack,
                                                 OpensearchContainer<?> opensearch) {
        return registry -> {
            registry.add("accessguard.s3.endpoint",
                    () -> localstack.getEndpointOverride(LocalStackContainer.Service.S3).toString());
            registry.add("accessguard.s3.region", localstack::getRegion);
            registry.add("accessguard.opensearch.endpoint", opensearch::getHttpHostAddress);
        };
    }

    /**
     * Stands in for what other systems provide in the compose stack: the S3
     * bucket (LocalStack init hook) and the documents table (ingestion-service
     * Flyway migration — kept in sync with its V1__documents_schema.sql).
     */
    @Bean
    ApplicationRunner testEnvironmentInitializer(S3Client s3Client, S3Properties s3Properties,
                                                 JdbcTemplate jdbcTemplate) {
        return args -> {
            try {
                s3Client.headBucket(HeadBucketRequest.builder().bucket(s3Properties.bucket()).build());
            } catch (NoSuchBucketException e) {
                s3Client.createBucket(CreateBucketRequest.builder().bucket(s3Properties.bucket()).build());
            }
            jdbcTemplate.execute("CREATE SCHEMA IF NOT EXISTS identity");
            // Mirror of identity-service's V2 migration, minus the principals
            // FK: these tests seed permission rows directly and never need
            // principal records.
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS identity.document_permissions (
                        id           uuid PRIMARY KEY,
                        document_id  uuid NOT NULL,
                        principal_id uuid NOT NULL,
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
                        status             text NOT NULL CHECK (status IN ('UPLOADED', 'CHUNKING', 'EMBEDDED', 'FAILED')),
                        failure_reason     text,
                        created_at         timestamptz NOT NULL,
                        updated_at         timestamptz NOT NULL
                    )
                    """);
        };
    }

    @Bean
    @Primary
    EmbeddingModel stubEmbeddingModel() {
        return new StubEmbeddingModel();
    }
}
