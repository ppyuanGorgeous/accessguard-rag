# AccessGuard RAG

A Java 21 and Spring Boot platform for document ingestion, vector retrieval, and question answering with tenant and document permissions. Kafka connects six services; PostgreSQL stores identity and document metadata, S3 stores originals, and OpenSearch stores searchable chunks and access-control fields.

## Features

- Upload documents and process them asynchronously through extraction, chunking, embedding, and indexing.
- Resolve the caller's current user and group identities from PostgreSQL on each retrieval request.
- Apply tenant, allow, and explicit-deny filters inside the OpenSearch k-NN query.
- Generate answers from retrieved chunks and return application-built citations; skip generation when no accessible context is found.
- Synchronize document ACL changes into the index, reconcile drift, and record query and permission events in an append-only audit table.
- Explore queries, permissions, and audit records through a static browser demo.

## Architecture

```text
Upload API -> S3 + PostgreSQL -> Kafka -> Extraction/chunking/embedding -> OpenSearch
Identity/permissions -> Kafka -> ACL synchronization --------------------^
JWT query -> current memberships -> filtered vector search -> answer + citations
Query and permission events -> Kafka -> audit records and replay tools
```

| Module | Port | Responsibility |
| --- | --- | --- |
| `identity-service` | 8081 | Tenants, users, groups, document grants, development JWTs |
| `ingestion-service` | 8082 | Multipart uploads, S3 originals, document metadata |
| `chunking-embedding-service` | 8083 | Text extraction, Titan embeddings, initial indexing |
| `permission-sync-service` | 8084 | Index ACL updates, reconciliation, sync-failure events |
| `retrieval-service` | 8085 | JWT validation, permission-aware retrieval, answer generation |
| `audit-service` | 8086 | Audit queries and permission-sync replay |
| `platform-events` | — | Shared Kafka event contracts |

Document permissions are stored as principal IDs rather than expanded membership lists. Membership changes are read on the next query; document ACL changes reach OpenSearch asynchronously through the sync service and reconciliation.

## Local setup

Prerequisites: Java 21, Docker with Compose, and sufficient memory for PostgreSQL, Kafka, OpenSearch, and LocalStack. Maven is supplied by the wrapper. PowerShell is needed only for the supplied demo scripts; Node.js is optional for the browser demo.

Start the infrastructure from the repository root:

```sh
docker compose up -d --wait
sh mvnw clean install
```

Compose starts infrastructure only. Run each application in its own terminal:

```sh
sh mvnw -pl identity-service spring-boot:run
sh mvnw -pl ingestion-service spring-boot:run
sh mvnw -pl chunking-embedding-service spring-boot:run
sh mvnw -pl permission-sync-service spring-boot:run
sh mvnw -pl retrieval-service spring-boot:run
sh mvnw -pl audit-service spring-boot:run
```

Use `-pl <module>` without `-am` for `spring-boot:run`; the initial reactor install makes the parent and shared events module available to these separate runs. On Windows, use `mvnw.cmd` instead of `sh mvnw`.

Health endpoints are `/actuator/health` on each service's port. Optional PowerShell helpers:

```powershell
./scripts/verify-stack.ps1
./scripts/seed-demo-data.ps1
```

The seed script creates sample tenants, principals, groups, and documents. Successful embedding and answer generation require configured Bedrock access.

Start the optional demo after the services and sample data are ready:

```sh
node frontend/serve.js
```

Open `http://localhost:8090`. Backend URLs are configured in `frontend/config.js`.

## Configuration

Each service has `src/main/resources/application.yml`. Spring properties can be overridden through environment variables or an external configuration file.

| Setting | Current local default |
| --- | --- |
| PostgreSQL | `jdbc:postgresql://localhost:5432/accessguard` |
| Kafka | `localhost:9092` |
| S3 | LocalStack at `http://localhost:4566`, bucket `accessguard-documents` |
| OpenSearch | `http://localhost:9200`, `document-chunks` index |
| Embedding | `amazon.titan-embed-text-v2:0`, region `ap-south-1` |
| Generation | `apac.amazon.nova-lite-v1:0`, region `ap-south-1` |
| Retrieval | Top 5 permitted chunks |
| Chunking | 2,000 characters with 200-character overlap |

Bedrock uses the AWS SDK default credentials chain. Configure an AWS profile, environment credentials, or an appropriate workload role, with model invocation access and available quota in the selected region. Runtime embedding and generation requests may incur AWS charges; automated tests replace these models with stubs.

To use OpenSearch Serverless, configure its endpoint and activate the `serverless` profile on chunking, permission sync, and retrieval. See [DEPLOYMENT.md](DEPLOYMENT.md) for the required policies and settings.

The checked-in database and JWT settings are development defaults. Compose publishes infrastructure ports without restricting them to loopback, OpenSearch security is disabled locally, and the demo's token issuer and administrative APIs assume a trusted development environment. Restrict network exposure and configure authentication, secrets, and CORS before deploying beyond that environment.

## API overview

Paths below use UUID tenant, principal, and document IDs. The query endpoint requires an `Authorization: Bearer` JWT issued for an existing principal.

| Service | Method and path | Operation |
| --- | --- | --- |
| Identity | `POST /api/tenants` | Create a tenant |
| Identity | `POST /api/tenants/{tenantId}/principals` | Create a user or group |
| Identity | `POST /api/tenants/{tenantId}/principals/{principalId}/token` | Issue a development token |
| Identity | `PUT /api/tenants/{tenantId}/documents/{documentId}/permissions/{principalId}` | Set `READ` or `DENY` |
| Identity | `DELETE /api/tenants/{tenantId}/documents/{documentId}/permissions/{principalId}` | Revoke a grant |
| Ingestion | `POST /api/tenants/{tenantId}/documents` | Upload multipart `file`, `ownerPrincipalId`, optional `title` |
| Ingestion | `GET /api/tenants/{tenantId}/documents/{documentId}` | Read processing status |
| Retrieval | `POST /api/query` | Ask a question and receive answer/citations |
| Sync | `POST /api/reconciliation/trigger` | Run an ACL reconciliation |
| Audit | `GET /api/tenants/{tenantId}/audit/queries?principalId={principalId}` | Query retrieval audit records |
| Audit | `POST /api/tenants/{tenantId}/audit/sync-failures/{auditLogId}/replay` | Request an asynchronous resync |

Example query with a previously issued token:

```sh
curl http://localhost:8085/api/query \
  -H "Authorization: Bearer $ACCESSGUARD_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"question":"What is the document retention policy?"}'
```

See [DEMO.md](DEMO.md) for complete permission and audit examples, and the [chunking service guide](chunking-embedding-service/README.md) for pipeline details.

## Testing

```sh
sh mvnw clean verify
sh mvnw -pl chunking-embedding-service -am test
```

The suite includes unit tests and Testcontainers integration tests for PostgreSQL, Kafka, LocalStack, and OpenSearch. Embedding and chat implementations are replaced by deterministic test stubs. Coverage includes tenant isolation, deny precedence, group removal, ACL synchronization, ingestion failures, and audit behavior. These commands describe the existing suite; no new execution or performance result is claimed here.

## Implementation boundaries

- PDF and plain-text extraction are implemented. DOCX uploads are accepted but extraction records an explicit failure; OCR is not provided.
- Chunking is character-based, and embedding requests are processed serially with bounded retries.
- Group membership is not nested. Authentication uses development HS256 tokens rather than an external identity provider.
- Some services read shared PostgreSQL schemas directly. ACL synchronization is asynchronous, and scan limits are intended for demonstration-scale datasets.
- Rate limiting, an API gateway, PII masking, and Bedrock Guardrails are not implemented.

## License

Distributed under the [MIT License](LICENSE).
