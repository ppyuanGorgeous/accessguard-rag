# Access-Controlled RAG — Phase 1 Build Plan

**Project codename:** `AccessGuard RAG`
**Stack:** Java 21 · Spring Boot 3 / Spring AI · Apache Kafka · AWS Bedrock (Titan Embeddings v2 + Claude) · PostgreSQL (relational metadata) + OpenSearch (self-managed locally, OpenSearch Serverless in AWS) for vector search · S3

**Local vs. cloud vector store:** OpenSearch Serverless is AWS-managed and can't run in Docker Compose. Develop against self-managed OpenSearch locally (Docker image, k-NN plugin enabled), and deploy to OpenSearch Serverless with a vector-search collection in AWS. Index mappings and query DSL are compatible across both, so the cutover is a config change, not a rewrite — worth stating explicitly in your README as a deliberate dev/prod parity decision.

**Goal:** A multi-tenant RAG platform where retrieval respects document-level and group-level permissions in real time — permission changes propagate through Kafka and are enforced at query time, not just at the UI. This becomes the reusable engine that LegalEase 2.0 (Phase 2) builds on top of.

---

## 1. Service Architecture

Six focused microservices. Each is independently deployable and owns its own data.

### 1.1 Identity & Permission Service
**Owns:** users, groups, tenants, and the source-of-truth ACLs (who can see what).
- REST API to manage principals (users/groups) and grant/revoke document access
- Simulates what a real system would sync from Google Drive/SharePoint/Confluence permission APIs
- On any permission change, publishes an event to `permission.changed`
- This is the service a real enterprise would eventually replace with a connector to their actual IdP (Okta/Azure AD) + source-system ACL sync — build it now as a clean interface so that swap is plausible later

### 1.2 Document Ingestion Service
**Owns:** raw document lifecycle — upload, storage, metadata.
- Accepts uploads (PDF/DOCX/TXT), stores raw file in S3
- Writes document metadata (tenant_id, owner, initial ACL) to Postgres
- Publishes `document.uploaded` event
- Consumes nothing — pure producer at this stage

### 1.3 Chunking & Embedding Service
**Owns:** turning raw documents into embedded, searchable chunks.
- Consumes `document.uploaded`
- Extracts text, chunks it (start simple: fixed-size with overlap; note in README that semantic chunking is a documented future improvement)
- Calls **Bedrock Titan Embeddings v2** for each chunk
- Writes chunk + embedding + **inherited ACL metadata** (tenant_id, allowed principal IDs, denied principal IDs) to the vector store
- Publishes `document.embedded`

### 1.4 Permission Sync Service
**Owns:** keeping the vector store's ACL metadata in sync with the source of truth — this is the heart of the "access-controlled" story.
- Consumes `permission.changed`
- Re-writes the ACL metadata fields on every affected chunk in the vector store (not the embeddings themselves — just the filterable metadata)
- Idempotent and replay-safe (a permission change event can be safely reprocessed without corrupting state)
- Publishes `permission.sync.completed` (or to a DLQ topic on failure — see §3)
- **This is the service you'll spend the most design time on. It's also your best interview talking point.**

### 1.5 Retrieval & Query Service (Spring AI + Bedrock)
**Owns:** the actual RAG query flow, with permission enforcement baked in.
- Accepts a query + authenticated user context (JWT with tenant_id + principal_id + group memberships)
- Builds a metadata filter from the user's identity *before* calling the vector store — pre-filtering, not post-filtering (post-filtering is the anti-pattern that leaks data under adversarial prompts)
- Retrieves top-K chunks that pass the filter, sends to Claude via Spring AI's `ChatClient` with Bedrock as the model provider
- Returns grounded answer + citations (which chunks/documents informed the answer)
- Publishes `query.audit` with: who asked, what filter was applied, which documents were retrieved, what was returned

### 1.6 Audit & Observability Service
**Owns:** the immutable trail proving the system enforced permissions correctly — this is what a security review will actually ask to see.
- Consumes `query.audit` and `permission.sync.completed`/`permission.sync.failed`
- Writes to an append-only audit log table (or a dedicated audit topic with long retention)
- Exposes a simple query API: "show me every query user X made" / "show me every permission change to document Y"

```
                    ┌─────────────────────┐
                    │ Identity & Permission│
                    │      Service          │
                    └──────────┬───────────┘
                               │ permission.changed
                               ▼
┌──────────────┐    document.uploaded   ┌──────────────────┐
│  Ingestion    │───────────────────────▶│ Chunking &        │
│  Service      │                         │ Embedding Service │
└──────────────┘                         └────────┬──────────┘
                                                    │ document.embedded
                                                    ▼
                    ┌──────────────────────────────────────┐
                    │   Vector Store (OpenSearch / Serverless) │
                    │   chunk + embedding + ACL metadata      │
                    └───────────────┬────────────────────────┘
                                    ▲
                     permission.changed │ (re-sync ACLs)
                    ┌───────────────┴────────┐
                    │  Permission Sync Service │
                    └─────────────────────────┘
                                    ▲
                                    │ filtered query
                    ┌───────────────┴────────┐        query.audit
                    │ Retrieval & Query        │─────────────────▶ Audit Service
                    │ Service (Spring AI +     │
                    │ Bedrock Claude)          │
                    └─────────────────────────┘
```

---

## 2. Data Model

### Postgres — relational metadata

**tenants**
| column | type |
|---|---|
| id | uuid PK |
| name | text |
| created_at | timestamp |

**principals** (users and groups, unified)
| column | type |
|---|---|
| id | uuid PK |
| tenant_id | uuid FK |
| type | enum(USER, GROUP) |
| external_id | text (e.g. Okta subject) |
| display_name | text |

**group_memberships**
| column | type |
|---|---|
| group_id | uuid FK → principals |
| member_id | uuid FK → principals |

**documents**
| column | type |
|---|---|
| id | uuid PK |
| tenant_id | uuid FK |
| owner_principal_id | uuid FK |
| s3_key | text |
| title | text |
| status | enum(UPLOADED, CHUNKING, EMBEDDED, FAILED) |
| created_at | timestamp |
| updated_at | timestamp |

**document_permissions** (source of truth ACL)
| column | type |
|---|---|
| id | uuid PK |
| document_id | uuid FK |
| principal_id | uuid FK |
| access_level | enum(READ, DENY) — explicit deny matters for group-exception cases |
| granted_at | timestamp |

**audit_log** (append-only)
| column | type |
|---|---|
| id | uuid PK |
| event_type | enum(QUERY, PERMISSION_CHANGE, SYNC_FAILURE) |
| tenant_id | uuid |
| principal_id | uuid |
| payload | jsonb |
| created_at | timestamp |

### Vector store — OpenSearch index

**Index:** `document-chunks`
Each chunk document needs the embedding **and** denormalized, filterable ACL fields — this denormalization is intentional and is the whole trick that makes retrieval-time filtering fast (filter first, vector-search second, not the other way around):

```json
{
  "chunk_id": "uuid",
  "document_id": "uuid",
  "tenant_id": "uuid",
  "text": "chunk content",
  "embedding": [0.0123, ...],
  "allowed_principal_ids": ["uuid1", "uuid2"],
  "denied_principal_ids": [],
  "source_doc_title": "string",
  "chunk_index": 0
}
```

**Index mapping notes:**
- `embedding` — `knn_vector` field, dimension matching Titan Embeddings v2 (1024 by default), with the HNSW algorithm
- `allowed_principal_ids` / `denied_principal_ids` — `keyword` arrays, not `text` — you need exact-match filtering, not analyzed/tokenized search
- `tenant_id` — `keyword`, always included in the filter as a hard boundary even before principal-level filtering (defense in depth: a bug in principal resolution should never be able to cross a tenant boundary)

**Query pattern:** use OpenSearch's k-NN query wrapped in a `bool` filter — this is what makes it "pre-filter, not post-filter": the ACL and tenant constraints are applied as a `filter` clause *inside* the k-NN query, so OpenSearch never scores or returns a chunk the user isn't allowed to see, rather than retrieving top-K and discarding disallowed ones afterward (which is the leaky pattern security reviewers flag).

```json
{
  "size": 5,
  "query": {
    "bool": {
      "filter": [
        { "term": { "tenant_id": "..." } },
        { "terms": { "allowed_principal_ids": ["user-id", "group-id-1", "group-id-2"] } }
      ],
      "must_not": [
        { "terms": { "denied_principal_ids": ["user-id", "group-id-1", "group-id-2"] } }
      ],
      "must": [
        { "knn": { "embedding": { "vector": [0.01, ...], "k": 5 } } }
      ]
    }
  }
}
```

At query time you resolve the user's full principal set (their own ID + every group they belong to) and pass it as the `terms` filter above.

---

## 3. Kafka Topics

| Topic | Producer | Consumer(s) | Key | Notes |
|---|---|---|---|---|
| `document.uploaded` | Ingestion Service | Chunking Service | `document_id` | Triggers the embedding pipeline |
| `document.embedded` | Chunking Service | (future: notification service) | `document_id` | Marks a doc as queryable |
| `permission.changed` | Identity Service | Permission Sync Service | `document_id` or `principal_id` | The core event for this whole project — carries grant/revoke details |
| `permission.sync.completed` | Permission Sync Service | Audit Service | `document_id` | Confirms ACL metadata is consistent |
| `permission.sync.dlq` | Permission Sync Service (on failure) | Audit Service, manual replay tooling | `document_id` | Never silently drop a failed permission sync — this is a security bug, not just a bug |
| `query.audit` | Retrieval Service | Audit Service | `principal_id` | Every query, every filter applied, every result returned |

**Design decisions worth defending in an interview:**
- Partition `permission.changed` by `document_id` so all changes to one document process in order (avoid race conditions where a grant and revoke land out of order).
- `permission.sync.dlq` exists because a silently-failed ACL sync means stale permissions — a user could retain access after being revoked. Treat this topic as a P1 alerting source, not a junk drawer.
- Consider a periodic **reconciliation job** (not Kafka-driven) that diffs the source-of-truth ACLs against vector-store metadata and re-publishes `permission.changed` for anything drifted — Kafka guarantees delivery, not correctness of your own consumer logic, so a belt-and-suspenders reconciliation loop is a genuinely senior touch.

---

## 4. Week-by-Week Milestones

**Week 1 — Foundations**
- Repo structure (multi-module Maven/Gradle, one module per service)
- Docker Compose: Postgres, Apache Kafka (+ Zookeeper or KRaft mode), self-managed OpenSearch (single-node, with the k-NN plugin enabled)
- Identity & Permission Service: schema + basic CRUD API for tenants/principals/groups
- Get one Kafka producer/consumer pair working end-to-end (a "hello world" event) before building real logic

**Week 2 — Ingestion + Chunking**
- Document Ingestion Service: upload endpoint, S3 storage, `document.uploaded` event
- Chunking Service: consume event, extract text (start with plain text/PDF via Apache PDFBox), fixed-size chunking
- Call Bedrock Titan Embeddings v2 for each chunk (get this integration working early — AWS auth/IAM setup often eats a day)
- Store chunks + embeddings in local OpenSearch (create the `document-chunks` index with the k-NN mapping), **without ACL metadata yet** — get the pipeline flowing first

**Week 3 — Permissions wired in**
- Add `document_permissions` table + grant/revoke API on Identity Service
- Identity Service publishes `permission.changed` on every grant/revoke
- Chunking Service updated to write initial ACL metadata (from document owner + explicit grants at upload time) into vector records
- Build the Permission Sync Service: consume `permission.changed`, update ACL metadata on all chunks for that document

**Week 4 — Retrieval with enforcement**
- Retrieval & Query Service: accept query + simulated auth context (JWT or simple header for now)
- Resolve user's full principal set (self + group memberships)
- Build the pre-filter k-NN query against OpenSearch (`bool` filter on `tenant_id` + `allowed_principal_ids`, `must_not` on `denied_principal_ids`, as shown in §2)
- Wire Spring AI `ChatClient` to Bedrock Claude, pass retrieved chunks as context, return grounded answer with citations

**Week 5 — Audit trail + failure handling**
- Audit Service: consume `query.audit`, `permission.sync.completed`
- Implement `permission.sync.dlq` + basic dead-letter handling in Permission Sync Service (retry with backoff, then DLQ)
- Build the reconciliation job (scheduled task comparing source ACLs vs. vector metadata)
- Write the "prove it works" test: revoke access mid-conversation, confirm next query immediately excludes that document

**Week 6 — Hardening + demo polish**
- Cut over from local OpenSearch to an OpenSearch Serverless collection in AWS (recreate the index mapping, point the services at the new endpoint via config/env var — no code changes if you've kept the OpenSearch client configuration external)
- Multi-tenant test data: 2–3 fake tenants, overlapping users, some group-based grants, some explicit denies
- Load a realistic document set (20–30 docs) so retrieval quality is visible, not trivial
- Write the security-review-style README: "how do you guarantee the LLM won't leak a document the user can't see" — answer it in writing, the way a real vendor doc would
- Record a short demo: (1) query as User A, see results; (2) revoke a permission; (3) same query re-run, show the document is gone; (4) show the audit log proving it

**Optional Week 7 — Stretch goals (only if time allows)**
- Swap fixed-size chunking for a smarter strategy (semantic/recursive chunking)
- Add Bedrock Guardrails for PII masking on retrieved content
- Add a minimal React/HTML front end so it's demoable without curl/Postman

---

## 5. What "done" looks like for Phase 1

A working system where you can, live in an interview:
1. Upload documents as different users across different tenants
2. Grant/revoke access via API and show the change propagate through Kafka within seconds
3. Run the same query as two different users and get different (correctly filtered) results
4. Pull up the audit log and show exactly why each result was included or excluded

That four-step demo *is* the portfolio piece. Everything else is supporting infrastructure.

---

**Next:** once this is stable, Phase 2 (LegalEase 2.0) becomes: swap in legal documents, add Bedrock Agents/AgentCore for the chat + action-taking layer, add Guardrails for PII/denied-topics, and wire an agent tool that calls your own incident-creation API — all sitting on top of the retrieval engine you've already proven works.
