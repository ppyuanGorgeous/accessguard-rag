# Chunking and Embedding Service

Consumes `document.uploaded` events and turns S3 originals into searchable OpenSearch chunks with inherited access-control metadata. It is a Java 21/Spring Boot service, using the shared `platform-events` module and Spring AI's embedding interface.

## Processing flow

1. Mark a known document `CHUNKING` and download its original from S3.
2. Extract UTF-8 plain text or PDF text with PDFBox.
3. Split text into overlapping character windows.
4. Embed each chunk through Bedrock Titan Embeddings v2.
5. Read the owner and current document grants from PostgreSQL.
6. Replace indexed chunks using deterministic document/chunk IDs.
7. Mark the document `EMBEDDED` and publish `document.embedded`.

A processing exception records `FAILED` and a reason. Unknown document events are ignored. Each embedding call has up to three attempts with exponential backoff; processing a failed document does not intentionally block subsequent documents.

The `document-chunks` index contains text, 1,024-dimensional vectors, tenant/document IDs, source titles, chunk positions, and allow/deny principal arrays. Group grants remain group IDs. Membership is resolved by retrieval; subsequent ACL changes are handled by permission sync and reconciliation.

## Run

From the repository root, start the infrastructure and install the reactor:

```sh
docker compose up -d --wait
sh mvnw clean install
sh mvnw -pl chunking-embedding-service spring-boot:run
```

Identity and ingestion must initialize their schemas before processing real uploads. The service listens on port 8083; `GET /actuator/health` is its health endpoint. Documents enter through the ingestion API, not a separate embedding REST endpoint.

## Configuration

Settings live in `src/main/resources/application.yml` and support Spring environment/property overrides.

| Property | Default |
| --- | --- |
| `accessguard.chunking.size` | `2000` characters |
| `accessguard.chunking.overlap` | `200` characters |
| `accessguard.embedding.model` | `amazon.titan-embed-text-v2:0` |
| `accessguard.embedding.region` | `ap-south-1` |
| `accessguard.opensearch.endpoint` | `http://localhost:9200` |
| `accessguard.opensearch.auth-mode` | `NONE` for local OpenSearch |
| `accessguard.opensearch.knn-engine` | `lucene` locally |
| `accessguard.s3.endpoint` | `http://localhost:4566` |
| `accessguard.s3.bucket` | `accessguard-documents` |
| `accessguard.s3.region` | `us-east-1` for LocalStack |

Bedrock uses the AWS SDK default credential chain and needs `bedrock:InvokeModel` access and model quota in the configured region. Runtime embedding invokes a real cloud service and may incur charges. The LocalStack S3 client uses development-only placeholder credentials. Activate the `serverless` Spring profile and follow [deployment instructions](../DEPLOYMENT.md) for OpenSearch Serverless.

## Tests

```sh
sh mvnw -pl chunking-embedding-service -am test
```

Run from the repository root with Docker available. Unit tests cover text processing; integration tests use PostgreSQL, Kafka, LocalStack S3, and OpenSearch containers. A deterministic `EmbeddingModel` stub avoids Bedrock calls. This guide does not claim a new test run.

## Boundaries

DOCX extraction is not implemented, and scanned PDFs have no OCR path. Chunk size measures characters rather than tokens. Embeddings are requested serially; the index mapping expects 1,024 dimensions. Initial ACLs are read across database schemas, and concurrent permission changes depend on subsequent synchronization/reconciliation. Reindexing deletes old chunks before writing the new set, so replacement is not an atomic index swap.

See the [platform README](../README.md) for APIs, setup, and the [MIT License](../LICENSE).
