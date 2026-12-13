package com.accessguard.ingestion.api;

import com.accessguard.events.DocumentUploadedEvent;
import com.accessguard.events.Topics;
import com.accessguard.ingestion.TestcontainersConfiguration;
import com.accessguard.ingestion.api.dto.DocumentResponse;
import com.accessguard.ingestion.config.S3Properties;
import com.accessguard.ingestion.domain.DocumentStatus;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.testcontainers.kafka.KafkaContainer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class IngestionApiIntegrationTest {

    private static final ParameterizedTypeReference<List<DocumentResponse>> DOCUMENT_LIST =
            new ParameterizedTypeReference<>() {
            };

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private S3Client s3Client;

    @Autowired
    private S3Properties s3Properties;

    // The container itself, not @Value("${spring.kafka.bootstrap-servers}"):
    // @ServiceConnection feeds the app ConnectionDetails without setting that
    // property, so the property would still point at the compose broker.
    @Autowired
    private KafkaContainer kafkaContainer;

    @Test
    void uploadStoresFilePersistsMetadataAndPublishesEvent() {
        UUID tenantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        byte[] content = "the quick brown fox".getBytes(StandardCharsets.UTF_8);

        // Subscribe before uploading so the event cannot be missed.
        try (Consumer<String, DocumentUploadedEvent> consumer = newEventConsumer()) {
            consumer.subscribe(List.of(Topics.DOCUMENT_UPLOADED));

            ResponseEntity<DocumentResponse> response =
                    upload(tenantId, ownerId, "my report.txt", content, null);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            assertThat(response.getHeaders().getLocation()).isNotNull();
            DocumentResponse document = response.getBody();
            assertThat(document.tenantId()).isEqualTo(tenantId);
            assertThat(document.ownerPrincipalId()).isEqualTo(ownerId);
            assertThat(document.status()).isEqualTo(DocumentStatus.UPLOADED);
            // Filename is sanitized (space -> underscore) and defaulted as title.
            assertThat(document.title()).isEqualTo("my_report.txt");
            assertThat(document.s3Key())
                    .isEqualTo("%s/%s/my_report.txt".formatted(tenantId, document.id()));

            byte[] stored = s3Client.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(s3Properties.bucket())
                    .key(document.s3Key())
                    .build()).asByteArray();
            assertThat(stored).isEqualTo(content);

            DocumentResponse fetched = restTemplate.getForObject(
                    "/api/tenants/%s/documents/%s".formatted(tenantId, document.id()),
                    DocumentResponse.class);
            assertThat(fetched).isEqualTo(document);

            ConsumerRecord<String, DocumentUploadedEvent> record =
                    awaitEventForDocument(consumer, document.id());
            assertThat(record.key()).isEqualTo(document.id().toString());
            DocumentUploadedEvent event = record.value();
            assertThat(event.tenantId()).isEqualTo(tenantId);
            assertThat(event.ownerPrincipalId()).isEqualTo(ownerId);
            assertThat(event.s3Key()).isEqualTo(document.s3Key());
            assertThat(event.title()).isEqualTo(document.title());
            assertThat(event.contentType()).isEqualTo("text/plain");
            assertThat(event.occurredAt()).isNotNull();
        }
    }

    @Test
    void uploadWithExplicitTitleKeepsIt() {
        ResponseEntity<DocumentResponse> response = upload(
                UUID.randomUUID(), UUID.randomUUID(), "raw-name.txt", "content".getBytes(), "Quarterly Report");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().title()).isEqualTo("Quarterly Report");
    }

    @Test
    void rejectsUnsupportedFileType() {
        ResponseEntity<ProblemDetail> response = uploadForProblem(
                UUID.randomUUID(), UUID.randomUUID(), "malware.exe", "MZ".getBytes());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getDetail()).contains("Unsupported file type");
    }

    @Test
    void rejectsEmptyFile() {
        ResponseEntity<ProblemDetail> response = uploadForProblem(
                UUID.randomUUID(), UUID.randomUUID(), "empty.txt", new byte[0]);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getDetail()).contains("empty");
    }

    @Test
    void unknownDocumentReturns404() {
        ResponseEntity<ProblemDetail> response = restTemplate.getForEntity(
                "/api/tenants/%s/documents/%s".formatted(UUID.randomUUID(), UUID.randomUUID()),
                ProblemDetail.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void documentIsInvisibleFromAnotherTenant() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        DocumentResponse document = upload(tenantA, UUID.randomUUID(), "secret.txt", "s".getBytes(), null).getBody();

        ResponseEntity<ProblemDetail> crossTenantGet = restTemplate.getForEntity(
                "/api/tenants/%s/documents/%s".formatted(tenantB, document.id()), ProblemDetail.class);
        assertThat(crossTenantGet.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<List<DocumentResponse>> tenantBList = restTemplate.exchange(
                "/api/tenants/%s/documents".formatted(tenantB), HttpMethod.GET, HttpEntity.EMPTY, DOCUMENT_LIST);
        assertThat(tenantBList.getBody()).isEmpty();

        ResponseEntity<List<DocumentResponse>> tenantAList = restTemplate.exchange(
                "/api/tenants/%s/documents".formatted(tenantA), HttpMethod.GET, HttpEntity.EMPTY, DOCUMENT_LIST);
        assertThat(tenantAList.getBody()).containsExactly(document);
    }

    // --- helpers ---

    private ResponseEntity<DocumentResponse> upload(UUID tenantId, UUID ownerId, String filename,
                                                    byte[] content, String title) {
        return restTemplate.postForEntity(
                "/api/tenants/%s/documents".formatted(tenantId),
                multipartRequest(ownerId, filename, content, title),
                DocumentResponse.class);
    }

    private ResponseEntity<ProblemDetail> uploadForProblem(UUID tenantId, UUID ownerId, String filename,
                                                           byte[] content) {
        return restTemplate.postForEntity(
                "/api/tenants/%s/documents".formatted(tenantId),
                multipartRequest(ownerId, filename, content, null),
                ProblemDetail.class);
    }

    private HttpEntity<MultiValueMap<String, Object>> multipartRequest(UUID ownerId, String filename,
                                                                       byte[] content, String title) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        body.add("ownerPrincipalId", ownerId.toString());
        if (title != null) {
            body.add("title", title);
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return new HttpEntity<>(body, headers);
    }

    private Consumer<String, DocumentUploadedEvent> newEventConsumer() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        return new DefaultKafkaConsumerFactory<>(
                props,
                new StringDeserializer(),
                new JsonDeserializer<>(DocumentUploadedEvent.class, false))
                .createConsumer();
    }

    /** Other tests publish to the same topic, so scan for our document id. */
    private ConsumerRecord<String, DocumentUploadedEvent> awaitEventForDocument(
            Consumer<String, DocumentUploadedEvent> consumer, UUID documentId) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            ConsumerRecords<String, DocumentUploadedEvent> records = consumer.poll(Duration.ofMillis(500));
            for (ConsumerRecord<String, DocumentUploadedEvent> record : records) {
                if (record.value() != null && documentId.equals(record.value().documentId())) {
                    return record;
                }
            }
        }
        return fail("No %s event for document %s within 30s".formatted(Topics.DOCUMENT_UPLOADED, documentId));
    }
}
