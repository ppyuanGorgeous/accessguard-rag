package com.accessguard.ingestion;

import com.accessguard.ingestion.config.S3Properties;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;

/**
 * Real Postgres, Kafka and LocalStack S3 for tests, same versions as
 * docker-compose. Identical context config across test classes means Spring's
 * context cache starts each container once per test run.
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
    DynamicPropertyRegistrar s3ConnectionProperties(LocalStackContainer localstack) {
        return registry -> {
            registry.add("accessguard.s3.endpoint",
                    () -> localstack.getEndpointOverride(LocalStackContainer.Service.S3).toString());
            registry.add("accessguard.s3.region", localstack::getRegion);
        };
    }

    /**
     * Plays the role of scripts/localstack-init-s3.sh in the compose stack:
     * the application assumes the bucket exists, it never creates it.
     */
    @Bean
    ApplicationRunner testBucketInitializer(S3Client s3Client, S3Properties properties) {
        return args -> {
            try {
                s3Client.headBucket(HeadBucketRequest.builder().bucket(properties.bucket()).build());
            } catch (NoSuchBucketException e) {
                s3Client.createBucket(CreateBucketRequest.builder().bucket(properties.bucket()).build());
            }
        };
    }
}
