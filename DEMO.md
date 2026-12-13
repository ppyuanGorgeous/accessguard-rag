# Demo script

A copy-pasteable, rehearsable walkthrough of the actual four-step proof
this project exists to make, plus one extra beat showing the subtlest case
this system handles: an explicit deny inside a group grant. Every command
below is real PowerShell against the real running services — nothing here
is illustrative pseudocode.

**Run this cold, weeks from now, exactly as written.** If a step doesn't
behave as described, that's a real regression worth investigating, not a
demo script problem.

## Before you start

1. `docker compose up -d --wait`, then `.\scripts\verify-stack.ps1` to
   confirm the stack is actually healthy.
2. Start all six services (see README.md's Setup section) — either against
   local OpenSearch (the default) or OpenSearch Serverless (the
   `serverless` profile, per DEPLOYMENT.md). Either way, nothing below
   changes.
3. `.\scripts\seed-demo-data.ps1` — this demo uses Acme Corp's seeded data
   (Alice, Bob, Carol, Dave, the engineering-team group, and the "Q3
   Architecture Roadmap" / "Employee Handbook" documents) exactly as the
   seed script creates them.
4. **This demo calls Bedrock for real** — Titan Embeddings v2 for retrieval
   and Amazon Nova Lite for generation (see README.md's Known Limitations
   for why Nova Lite rather than Claude Sonnet 5). Both are verified working;
   if a step returns a throttling error, it is a transient rate limit, not a
   configuration problem — wait a moment and retry.

Run this once at the top of your session — every step below depends on it:

```powershell
$IdentityBaseUrl  = "http://localhost:8081"
$RetrievalBaseUrl = "http://localhost:8085"

$tenants = Invoke-RestMethod -Uri "$IdentityBaseUrl/api/tenants" -Method Get
$acme = ($tenants | Where-Object { $_.name -eq "Acme Corp" }).id

$principals = Invoke-RestMethod -Uri "$IdentityBaseUrl/api/tenants/$acme/principals" -Method Get
$alice = ($principals | Where-Object { $_.externalId -eq "alice@acme.example" }).id
$bob   = ($principals | Where-Object { $_.externalId -eq "bob@acme.example" }).id
$carol = ($principals | Where-Object { $_.externalId -eq "carol@acme.example" }).id
$dave  = ($principals | Where-Object { $_.externalId -eq "dave@acme.example" }).id

$documents = Invoke-RestMethod -Uri "http://localhost:8082/api/tenants/$acme/documents" -Method Get
$roadmapDoc  = ($documents | Where-Object { $_.title -eq "Q3 Architecture Roadmap" }).id
$handbookDoc = ($documents | Where-Object { $_.title -eq "Employee Handbook" }).id

function Get-Token([string]$PrincipalId) {
    $t = Invoke-RestMethod -Uri "$IdentityBaseUrl/api/tenants/$acme/principals/$PrincipalId/token" -Method Post
    return $t.token
}

function Query([string]$Token, [string]$Question) {
    return Invoke-RestMethod -Uri "$RetrievalBaseUrl/api/query" -Method Post `
        -ContentType "application/json" -Headers @{ Authorization = "Bearer $Token" } `
        -Body (@{ question = $Question } | ConvertTo-Json)
}

Write-Host "Acme Corp: $acme"
Write-Host "Alice: $alice / Bob: $bob / Carol: $carol / Dave: $dave"
Write-Host "Q3 Architecture Roadmap: $roadmapDoc / Employee Handbook: $handbookDoc"
```

---

## Step 1 — Query as Alice, see permission-filtered results with citations

Alice is in the `engineering-team` group, which has READ on "Q3
Architecture Roadmap."

```powershell
$aliceToken = Get-Token $alice
$result = Query $aliceToken "What are the engineering priorities for this quarter?"
$result.answer
$result.citations | Format-Table index, title, documentId
```

**Expected:** `$result.citations` includes "Q3 Architecture Roadmap." The
answer is grounded in that document's actual content (Q3 priorities:
migrating the billing service, the event-sourcing pilot, the latency
target) — say out loud that this is retrieved content, not the model's
general knowledge, and that's provable because of the next step.

## Step 2 — Query as Bob: the explicit-deny-within-a-group case

Bob is **also** in `engineering-team` — the same group grant Alice used
above — but Bob is explicitly `DENY`-listed on this specific document. This
is the subtlest and most commonly mis-implemented case in a system like
this: a group ALLOW does not override an individual, more specific DENY.

```powershell
$bobToken = Get-Token $bob
$result = Query $bobToken "What are the engineering priorities for this quarter?"
$result.answer
$result.citations | Format-Table index, title, documentId
```

**Expected:** `$result.citations` does **not** include "Q3 Architecture
Roadmap," even though Bob is in the exact same group Alice used to see it.
If nothing else in Acme's corpus is semantically close to this question,
`$result.citations` may be empty and `$result.answer` will be the
zero-accessible-information response — that is the correct, secure
behavior, not a bug: see README.md § "Zero accessible chunks means zero
calls to the model."

## Step 3 — Query as Dave, before the revoke

Dave has a **direct** individual grant (not a group grant) on "Employee
Handbook."

```powershell
$daveToken = Get-Token $dave
$before = Query $daveToken "What is the PTO policy?"
$before.citations | Format-Table index, title, documentId
```

**Expected:** `$before.citations` includes "Employee Handbook."

## Step 4 — Revoke Dave's access, live

```powershell
Invoke-RestMethod -Uri "$IdentityBaseUrl/api/tenants/$acme/documents/$handbookDoc/permissions/$dave" -Method Delete
```

This publishes `permission.changed` (`changeType=REVOKED`), which
`permission-sync-service` picks up and re-syncs within a few seconds — no
manual OpenSearch step, no restart, no cache to clear.

```powershell
Start-Sleep -Seconds 5
```

## Step 5 — Re-run the exact same query as Dave

```powershell
$after = Query $daveToken "What is the PTO policy?"
$after.citations | Format-Table index, title, documentId
```

**Expected:** `$after.citations` no longer includes "Employee Handbook." No
new token was issued for Dave between steps 3 and 5 — same Bearer token,
different result, because access is resolved fresh against Postgres on
every single query, not cached in the token or anywhere else.

## Step 6 — Pull up the audit log and show why

Every query above is on the record. Show Dave's own query history — the
"before" and "after" results are both durably recorded, not just visible in
this terminal session:

```powershell
$AuditBaseUrl = "http://localhost:8086"
$daveQueries = Invoke-RestMethod -Uri "$AuditBaseUrl/api/tenants/$acme/audit/queries?principalId=$dave" -Method Get
$daveQueries.content | ForEach-Object {
    [PSCustomObject]@{
        question = $_.payload.question
        retrievedDocumentIds = ($_.payload.retrievedDocumentIds -join ", ")
        answered = $_.payload.answered
        createdAt = $_.createdAt
    }
} | Format-Table -AutoSize
```

**Expected:** two rows for "What is the PTO policy?" — the earlier one with
`$handbookDoc` in `retrievedDocumentIds`, the later one without it.

Now show *why* — the permission history for the document itself, which
records the actual revoke event, not just its effect:

```powershell
$handbookHistory = Invoke-RestMethod -Uri "$AuditBaseUrl/api/tenants/$acme/audit/permission-changes?documentId=$handbookDoc" -Method Get
$handbookHistory.content | ForEach-Object {
    [PSCustomObject]@{
        principalId = $_.principalId
        changeType  = $_.payload.changeType
        accessLevel = $_.payload.accessLevel
        createdAt   = $_.createdAt
    }
} | Format-Table -AutoSize
```

**Expected:** a row showing `principalId = $dave`, `changeType = REVOKED` —
the durable record of exactly the action taken in Step 4, with a
timestamp that lines up with the moment Dave's results changed in Step 5.

---

That's the whole proof: two users, two different permission-filtered
results from the same question; a live revoke with no re-sync step;
the same query immediately reflecting it; and an audit trail that shows
both the effect and the cause, independently of anything said out loud
during the demo itself.
