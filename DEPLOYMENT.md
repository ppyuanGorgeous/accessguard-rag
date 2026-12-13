# Deploying against OpenSearch Serverless

This is the Week 6 cutover: swap the vector store from local self-managed
OpenSearch (docker-compose) to a real OpenSearch Serverless collection in
AWS. Postgres, Kafka, and S3 stay exactly as they are today — this only
changes where `chunking-embedding-service`, `permission-sync-service`, and
`retrieval-service` send OpenSearch requests, and how those requests are
authenticated.

**Read this whole page before running anything.** The steps have a strict
order (encryption policy → network policy → data access policy → IAM
permissions → collection), and skipping the ordering, or missing either half
of the two-layer permission model in step 4, is the single most common way
people get stuck with a 403 they can't explain.

## Before you start

- AWS CLI v2, configured with credentials that can create OpenSearch
  Serverless resources (see the IAM policy in step 0 below).
- Know which AWS region you're deploying into. This project's Bedrock calls
  already target `ap-south-1` — using the same region for the collection
  isn't required, but keeps everything in one place.
- Get your own principal ARN (you'll need it below):
  ```
  aws sts get-caller-identity --query Arn --output text
  ```

Pick names once and reuse them throughout:

| What | Example used below |
|---|---|
| Collection name | `accessguard-chunks` |
| Region | `ap-south-1` |

## Step 0 — IAM permissions for *creating* the collection

This is a control-plane concern (creating/managing OpenSearch Serverless
resources), separate from the data-plane permissions in step 4. If the
identity running the commands below gets `AccessDenied`, attach this policy
to it first (console: IAM → your user/role → Add permissions → JSON):

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": [
        "aoss:CreateCollection",
        "aoss:ListCollections",
        "aoss:BatchGetCollection",
        "aoss:DeleteCollection",
        "aoss:CreateAccessPolicy",
        "aoss:ListAccessPolicies",
        "aoss:UpdateAccessPolicy",
        "aoss:DeleteAccessPolicy",
        "aoss:CreateSecurityPolicy",
        "aoss:ListSecurityPolicies",
        "aoss:UpdateSecurityPolicy",
        "aoss:DeleteSecurityPolicy",
        "iam:ListUsers",
        "iam:ListRoles"
      ],
      "Resource": "*"
    }
  ]
}
```

## Step 1 — Encryption policy

Required before a collection can be created. `AWSOwnedKey: true` uses an
AWS-managed key — no KMS setup needed for a demo deployment.

```bash
cat > encryption-policy.json <<'EOF'
{
  "Rules": [
    { "ResourceType": "collection", "Resource": ["collection/accessguard-chunks"] }
  ],
  "AWSOwnedKey": true
}
EOF

aws opensearchserverless create-security-policy \
  --name accessguard-encryption \
  --type encryption \
  --policy file://encryption-policy.json \
  --region ap-south-1
```

## Step 2 — Network policy

**Deliberate simplification for a demo/portfolio deployment:** this opens
public access to both the collection endpoint and its OpenSearch Dashboards
endpoint. A production deployment would restrict this to a VPC endpoint
instead (`SourceVPCEs`) — call this out explicitly if anyone reviewing this
asks about it; it's a documented tradeoff, not an oversight. Public access
does **not** bypass the data access policy in step 4 — that's still what
actually controls who can read/write data.

```bash
cat > network-policy.json <<'EOF'
[
  {
    "Description": "Public access for accessguard-chunks",
    "Rules": [
      { "ResourceType": "dashboard", "Resource": ["collection/accessguard-chunks"] },
      { "ResourceType": "collection", "Resource": ["collection/accessguard-chunks"] }
    ],
    "AllowFromPublic": true
  }
]
EOF

aws opensearchserverless create-security-policy \
  --name accessguard-network \
  --type network \
  --policy file://network-policy.json \
  --region ap-south-1
```

## Step 3 — Data access policy

This is the piece people most often get wrong: it's a Serverless-specific
resource, entirely separate from IAM. Replace `PRINCIPAL_ARN` with the
output of `aws sts get-caller-identity` from the "before you start" section
— this should be the same identity the three OpenSearch-touching services
will run as (via the AWS default credentials chain).

```bash
cat > data-access-policy.json <<'EOF'
[
  {
    "Rules": [
      {
        "ResourceType": "collection",
        "Resource": ["collection/accessguard-chunks"],
        "Permission": [
          "aoss:CreateCollectionItems",
          "aoss:DescribeCollectionItems",
          "aoss:UpdateCollectionItems"
        ]
      },
      {
        "ResourceType": "index",
        "Resource": ["index/accessguard-chunks/*"],
        "Permission": [
          "aoss:CreateIndex",
          "aoss:DescribeIndex",
          "aoss:UpdateIndex",
          "aoss:DeleteIndex",
          "aoss:ReadDocument",
          "aoss:WriteDocument"
        ]
      }
    ],
    "Principal": ["PRINCIPAL_ARN"]
  }
]
EOF

aws opensearchserverless create-access-policy \
  --name accessguard-data-access \
  --type data \
  --policy file://data-access-policy.json \
  --region ap-south-1
```

## Step 4 — IAM permission for the *same* principal (the other half)

A data access policy alone is **not sufficient** — AWS requires the
principal to *also* hold the IAM action `aoss:APIAccessAll` (data-plane
access) directly. Miss this and every request 403s even though the data
access policy above looks correct. Attach this to the same
user/role named in step 3:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": ["aoss:APIAccessAll"],
      "Resource": "arn:aws:aoss:ap-south-1:ACCOUNT_ID:collection/*"
    }
  ]
}
```

(Add `"aoss:DashboardsAccessAll"` too if you ever want to browse the
collection's data through OpenSearch Dashboards in the console — not needed
for the app itself, which only calls the OpenSearch API.)

## Step 5 — Create the collection

`--standby-replicas DISABLED` roughly halves the minimum OCU footprint
(0.5 OCU indexing + 0.5 OCU search instead of 1+1) — worth it for a demo
that isn't running continuously.

```bash
aws opensearchserverless create-collection \
  --name accessguard-chunks \
  --type VECTORSEARCH \
  --standby-replicas DISABLED \
  --region ap-south-1
```

Creation takes a few minutes. Poll until `status` is `ACTIVE`:

```bash
aws opensearchserverless batch-get-collection \
  --names accessguard-chunks \
  --region ap-south-1
```

The same response's `collectionEndpoint` field is what you'll paste into
each service's config in the next step (looks like
`https://xxxxxxxxxx.ap-south-1.aoss.amazonaws.com`).

## Step 6 — Point the services at it

Each of the three OpenSearch-touching services has an
`application-serverless.yml` already checked in with placeholder values.
Edit the `endpoint` in each (same URL, all three) and `aws-region` if you
didn't use `ap-south-1`:

- `chunking-embedding-service/src/main/resources/application-serverless.yml`
- `permission-sync-service/src/main/resources/application-serverless.yml`
- `retrieval-service/src/main/resources/application-serverless.yml`

Then start **only these three** with the profile active — everything else
(`identity-service`, `ingestion-service`, `audit-service`) doesn't touch
OpenSearch and runs exactly as before, no profile needed:

| Service | Command |
|---|---|
| chunking-embedding-service | `./mvnw.cmd -pl chunking-embedding-service spring-boot:run -Dspring-boot.run.profiles=serverless` |
| permission-sync-service | `./mvnw.cmd -pl permission-sync-service spring-boot:run -Dspring-boot.run.profiles=serverless` |
| retrieval-service | `./mvnw.cmd -pl retrieval-service spring-boot:run -Dspring-boot.run.profiles=serverless` |

On startup, each of these three logs a `WARN` line confirming it's talking
to a real AWS endpoint via SigV4 — if you don't see it, the profile didn't
activate and you're still pointed at local OpenSearch.

Starting `chunking-embedding-service` this way also recreates the
`document-chunks` index automatically (`IndexInitializer` runs on every
startup, idempotently) — now with `engine: faiss` instead of `lucene`,
since Serverless vector-search collections don't support the Lucene k-NN
engine at all (only Faiss+HNSW). No manual index setup needed.

## Verifying it

The automated test suite (`./mvnw test` / `./mvnw verify`) intentionally
**stays 100% local**, run against Testcontainers-launched self-managed
OpenSearch — every one of the ~90 tests across all six weeks. This is a
deliberate decision, not a gap: a real Serverless collection takes minutes
to provision and bills continuously, so it's the wrong shape for a
per-test-run fixture. Nothing in the current suite calls a cluster-admin API
that Serverless doesn't expose (no `_cluster/health`, `_stats`, warmup, or
scripted updates anywhere in the codebase — `ChunkAclUpdater` was
specifically redesigned this week to avoid scripts entirely, for exactly
this reason), so there's no reason to believe the suite would behave
differently against a live collection; it's just never run there.

To verify the real thing: with the three services running against the
profile from step 6 (and `identity-service`, `ingestion-service`,
`audit-service` running normally), walk through **DEMO.md** end to end. That
*is* the live verification — if every step in DEMO.md works against this
endpoint, the cutover is proven.

## Tearing it down

OpenSearch Serverless bills continuously per OCU-hour, not per-request —
delete the collection when you're done recording/demoing, not just when you
stop the app processes:

```bash
aws opensearchserverless delete-collection --name accessguard-chunks --region ap-south-1
aws opensearchserverless delete-access-policy --name accessguard-data-access --type data --region ap-south-1
aws opensearchserverless delete-security-policy --name accessguard-network --type network --region ap-south-1
aws opensearchserverless delete-security-policy --name accessguard-encryption --type encryption --region ap-south-1
```

Delete the collection first, then its policies — AWS's own docs confirm a
network policy can't be removed while a collection it applies to still
exists, and deleting collection-before-policies is the safe order for all
four regardless.
