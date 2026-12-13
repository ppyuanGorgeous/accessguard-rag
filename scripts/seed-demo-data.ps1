<#
.SYNOPSIS
Seeds realistic multi-tenant demo data via the real identity-service and
ingestion-service APIs - not direct SQL, not a mock. Every entity created
here goes through the same validation, and every document upload publishes
the same document.uploaded event, that a real user's action would.

Creates 3 tenants (Acme Corp, Globex Corp, Initech), 5 users + 1 group per
tenant, and 25 documents spread across them. The document set is a walking
demonstration of every ACL case this system handles:
  - owner-only documents (no grants beyond the owner)
  - group-granted documents, including the subtle case of one group MEMBER
    explicitly DENIED despite the group's own READ grant
  - individual direct grants alongside group grants
  - zero cross-tenant visibility, which needs no special seeding - it falls
    out of every principal/document being tenant-scoped by construction

Idempotent: tenants and principals are looked up by name/externalId before
creating, and documents by title, so re-running this script does not create
duplicates. Group memberships and permission grants are idempotent by design
in the underlying API (PUT upsert / no-op-on-existing) regardless.

Documents are embedded for real via Bedrock Titan Embeddings v2 as they are
uploaded, reaching EMBEDDED status within a few seconds each.

Note on re-seeding: documents are matched by title, so an existing document
is skipped - including one stuck in FAILED. Embedding failures are terminal
(there is no auto-retry), so to genuinely re-embed, delete the document rows
and their permission rows first, then re-run this script.

.PARAMETER IdentityBaseUrl
Base URL of identity-service. Default http://localhost:8081.

.PARAMETER IngestionBaseUrl
Base URL of ingestion-service. Default http://localhost:8082.

.EXAMPLE
.\scripts\seed-demo-data.ps1
Run after `docker compose up -d --wait` with identity-service and
ingestion-service both running locally.
#>

param(
    [string]$IdentityBaseUrl = "http://localhost:8081",
    [string]$IngestionBaseUrl = "http://localhost:8082"
)

$ErrorActionPreference = "Stop"
$script:created = 0
$script:reused = 0

function Get-OrCreate-Tenant {
    param([string]$Name)
    $existing = Invoke-RestMethod -Uri "$IdentityBaseUrl/api/tenants" -Method Get
    $match = @($existing) | Where-Object { $_.name -eq $Name }
    if ($match) {
        $script:reused++
        Write-Host "  tenant '$Name' already exists" -ForegroundColor DarkGray
        return $match.id
    }
    $body = @{ name = $Name } | ConvertTo-Json
    $result = Invoke-RestMethod -Uri "$IdentityBaseUrl/api/tenants" -Method Post -ContentType "application/json" -Body $body
    $script:created++
    Write-Host "  created tenant '$Name'" -ForegroundColor Green
    return $result.id
}

function Get-OrCreate-Principal {
    param([string]$TenantId, [string]$Type, [string]$ExternalId, [string]$DisplayName)
    $existing = Invoke-RestMethod -Uri "$IdentityBaseUrl/api/tenants/$TenantId/principals" -Method Get
    $match = @($existing) | Where-Object { $_.externalId -eq $ExternalId }
    if ($match) {
        $script:reused++
        return $match.id
    }
    $body = @{ type = $Type; externalId = $ExternalId; displayName = $DisplayName } | ConvertTo-Json
    $result = Invoke-RestMethod -Uri "$IdentityBaseUrl/api/tenants/$TenantId/principals" -Method Post `
        -ContentType "application/json" -Body $body
    $script:created++
    Write-Host "  created $Type '$DisplayName' ($ExternalId)" -ForegroundColor Green
    return $result.id
}

function Add-GroupMember {
    param([string]$TenantId, [string]$GroupId, [string]$MemberId)
    Invoke-RestMethod -Uri "$IdentityBaseUrl/api/tenants/$TenantId/groups/$GroupId/members/$MemberId" -Method Put | Out-Null
}

function Grant-Permission {
    param([string]$TenantId, [string]$DocumentId, [string]$PrincipalId, [string]$AccessLevel)
    $body = @{ accessLevel = $AccessLevel } | ConvertTo-Json
    Invoke-RestMethod -Uri "$IdentityBaseUrl/api/tenants/$TenantId/documents/$DocumentId/permissions/$PrincipalId" `
        -Method Put -ContentType "application/json" -Body $body | Out-Null
}

function Get-OrCreate-Document {
    param([string]$TenantId, [string]$OwnerId, [string]$Title, [string]$Content)
    $existing = Invoke-RestMethod -Uri "$IngestionBaseUrl/api/tenants/$TenantId/documents" -Method Get
    $match = @($existing) | Where-Object { $_.title -eq $Title }
    if ($match) {
        $script:reused++
        Write-Host "  document '$Title' already exists ($($match.status))" -ForegroundColor DarkGray
        return $match.id
    }

    # curl.exe, not Invoke-RestMethod: Windows PowerShell 5.1's -Form
    # multipart support doesn't exist until PowerShell 6.1, and this is a
    # real multipart/form-data upload (file + form fields), not JSON.
    $tempFile = Join-Path $env:TEMP "$([guid]::NewGuid()).txt"
    Set-Content -Path $tempFile -Value $Content -Encoding utf8 -NoNewline
    try {
        $response = & curl.exe -s -X POST "$IngestionBaseUrl/api/tenants/$TenantId/documents" `
            -F "file=@$tempFile;type=text/plain" `
            -F "ownerPrincipalId=$OwnerId" `
            -F "title=$Title"
    }
    finally {
        Remove-Item $tempFile -ErrorAction SilentlyContinue
    }

    $result = $response | ConvertFrom-Json
    if (-not $result.id) {
        throw "Document upload failed for '$Title': $response"
    }
    $script:created++
    Write-Host "  uploaded document '$Title' ($($result.status))" -ForegroundColor Green
    return $result.id
}

function Test-ServicesReachable {
    try {
        Invoke-RestMethod -Uri "$IdentityBaseUrl/api/tenants" -Method Get | Out-Null
        Invoke-RestMethod -Uri "$IngestionBaseUrl/actuator/health" -Method Get | Out-Null
    }
    catch {
        throw "Can't reach identity-service ($IdentityBaseUrl) or ingestion-service ($IngestionBaseUrl). " +
              "Is docker-compose up and are both services running? " + $_.Exception.Message
    }
}

# --- content (embedded here, not committed as separate files, so the whole
# seed set is one reviewable artifact) ---

$Content = @{}

$Content["engineering-onboarding-guide"] = @'
Welcome to the Acme Corp engineering team. This guide covers your first two
weeks: repository access, local environment setup, our code review
standards, and the on-call rotation you'll join after your 30-day ramp-up.
Read the architecture overview before your first sprint planning session.
'@

$Content["q3-architecture-roadmap"] = @'
Q3 priorities: migrate the legacy billing service off the monolith, finish
the event-sourcing pilot for the order pipeline, and reduce p99 API latency
below 200ms. Engineering leads should flag any blocking dependency on the
platform team by the second week of the quarter.
'@

$Content["employee-handbook"] = @'
This handbook covers PTO policy, expense reporting, remote work guidelines,
and our code of conduct. All employees are expected to complete the annual
compliance training by the end of Q1. Questions go to the HR distribution
list, not individual HR staff directly.
'@

$Content["finance-q3-report"] = @'
Q3 revenue grew 12% quarter-over-quarter, driven primarily by enterprise
contract renewals. Operating expenses held flat against budget. The finance
team is finalizing Q4 projections for the board meeting; draft numbers are
confidential until the board has reviewed them.
'@

$Content["product-roadmap-2026"] = @'
2026 product priorities center on three themes: self-serve onboarding,
usage-based billing, and expanding the public API surface. Engineering
capacity for H1 is already allocated against the onboarding theme; billing
and API work are targeted for H2 pending headcount approval.
'@

$Content["compensation-bands"] = @'
Internal compensation bands by level and function, current as of this
fiscal year. This document is restricted to People team leadership; do not
forward or discuss specific figures outside of calibration meetings.
'@

$Content["api-design-guidelines"] = @'
All new public API endpoints must follow these conventions: resource nouns
in URLs, no verbs, pagination via cursor not offset, and every breaking
change gated behind a version bump. Review this before opening a design doc
for a new endpoint.
'@

$Content["customer-support-playbook"] = @'
Standard response templates for the five most common support tickets:
billing disputes, login issues, data export requests, feature requests, and
outage reports. Escalate anything involving a potential data exposure
immediately, don't wait for the weekly triage meeting.
'@

$Content["security-incident-postmortem"] = @'
Postmortem for the March authentication outage: a expired certificate on
the internal auth proxy caused a 40-minute service degradation. Root cause
was a missing renewal alert; remediation added automated certificate
expiry monitoring with a 30-day lead time.
'@

$Content["backend-service-slas"] = @'
Service level agreements for all backend services owned by this team:
99.9% uptime for the order API, 99.95% for the payments API, and a p95
latency target of 150ms across both. Breach of the payments API SLA
requires a same-day incident review.
'@

$Content["infrastructure-migration-plan"] = @'
Plan for migrating the remaining on-premises database instances to the
managed cloud offering over the next two quarters. Cutover is staged by
customer tier, starting with internal test tenants, then low-tier
customers, then enterprise accounts in the final phase.
'@

$Content["legal-contract-templates"] = @'
Standard templates for NDAs, vendor agreements, and customer master service
agreements. Any deviation from these templates requires legal review before
signature - do not modify the liability or indemnification clauses
without sign-off.
'@

$Content["sales-playbook-2026"] = @'
Updated sales playbook covering the new enterprise pricing tiers, objection
handling for the top five competitor comparisons, and the revised discount
approval matrix. Discounts above 20% now require VP sign-off regardless of
deal size.
'@

$Content["marketing-campaign-brief"] = @'
Brief for the Q2 product launch campaign: target audience, messaging
pillars, channel mix, and budget allocation across paid social, content,
and the partner co-marketing program. Final creative review is scheduled
two weeks before launch.
'@

$Content["vendor-nda-repository"] = @'
Index of all executed vendor NDAs, organized by vendor name and expiration
date. Several agreements are up for renewal this quarter - flag any vendor
relationship ending without a signed renewal to legal before the
expiration date.
'@

$Content["backend-architecture-decisions"] = @'
Architecture decision records for the backend team: why we chose an
event-driven design for order processing, why the payments service is
isolated in its own deployment unit, and the tradeoffs considered before
adopting the current message broker.
'@

$Content["partnership-agreement-draft"] = @'
Draft partnership agreement with a prospective integration partner,
covering revenue share, data handling obligations, and joint support
commitments. This is a working draft under active negotiation - do not
share externally until legal finalizes terms.
'@

$Content["infrastructure-runbook"] = @'
Runbook for the top ten operational alerts: what each alert means, the
first three diagnostic steps, and who to page if the issue isn't resolved
within fifteen minutes. Keep this updated whenever an alert's remediation
steps change.
'@

$Content["disaster-recovery-plan"] = @'
Disaster recovery plan covering the primary datacenter failover procedure,
backup restoration steps, and the quarterly failover drill schedule. RTO
target is four hours, RPO target is fifteen minutes for the primary
database.
'@

$Content["executive-strategy-memo"] = @'
Strategy memo for the leadership offsite: competitive positioning for the
next fiscal year, two potential acquisition targets under evaluation, and
the proposed org restructuring for the platform division. Highly
sensitive - offsite attendees only.
'@

$Content["employee-exit-procedures"] = @'
Standard offboarding checklist: revoke system access same-day, schedule
exit interview within one week, and process final compensation per the
applicable state's timeline requirements. HR business partners own this
end to end.
'@

$Content["support-escalation-guide"] = @'
Escalation paths for support tickets that can't be resolved at tier one:
who owns each product area, expected response times per severity level,
and the criteria for waking up an on-call engineer outside business hours.
'@

$Content["cloud-cost-optimization-report"] = @'
Analysis of current cloud spend by service, with recommendations to
right-size over-provisioned compute instances and move cold storage data
to a cheaper tier. Estimated savings of 18% if all recommendations are
implemented this quarter.
'@

$Content["hr-policy-updates-2026"] = @'
Summary of HR policy changes effective this year: updated parental leave
duration, revised remote work stipend, and a new internal mobility program
allowing employees to apply for open roles after twelve months in their
current position.
'@

$Content["oncall-rotation-schedule"] = @'
On-call rotation schedule for the next two quarters, including the
holiday coverage plan and the escalation contact for each week. Swap
requests must be submitted at least 48 hours before the shift start.
'@

# --- seed ---

Write-Host "Checking identity-service and ingestion-service are reachable..." -ForegroundColor Cyan
Test-ServicesReachable

Write-Host "`n=== Acme Corp ===" -ForegroundColor Cyan
$acme = Get-OrCreate-Tenant "Acme Corp"
$alice = Get-OrCreate-Principal $acme "USER" "alice@acme.example" "Alice (Engineering Lead)"
$bob   = Get-OrCreate-Principal $acme "USER" "bob@acme.example"   "Bob (Engineer)"
$carol = Get-OrCreate-Principal $acme "USER" "carol@acme.example" "Carol (HR Manager)"
$dave  = Get-OrCreate-Principal $acme "USER" "dave@acme.example"  "Dave (Finance Analyst)"
$erin  = Get-OrCreate-Principal $acme "USER" "erin@acme.example"  "Erin (Product Manager)"
$acmeEng = Get-OrCreate-Principal $acme "GROUP" "engineering-team" "Engineering Team"
Add-GroupMember $acme $acmeEng $alice
Add-GroupMember $acme $acmeEng $bob

$d = Get-OrCreate-Document $acme $alice "Engineering Onboarding Guide" $Content["engineering-onboarding-guide"]
# owner-only: no additional grants

$d = Get-OrCreate-Document $acme $alice "Q3 Architecture Roadmap" $Content["q3-architecture-roadmap"]
Grant-Permission $acme $d $acmeEng "READ"
Grant-Permission $acme $d $bob "DENY"   # group grants READ, but Bob is explicitly denied - deny wins

$d = Get-OrCreate-Document $acme $carol "Employee Handbook" $Content["employee-handbook"]
Grant-Permission $acme $d $dave "READ"
Grant-Permission $acme $d $erin "READ"

$d = Get-OrCreate-Document $acme $dave "Finance Q3 Report" $Content["finance-q3-report"]
Grant-Permission $acme $d $carol "READ"

$d = Get-OrCreate-Document $acme $erin "Product Roadmap 2026" $Content["product-roadmap-2026"]
Grant-Permission $acme $d $acmeEng "READ"

$d = Get-OrCreate-Document $acme $carol "Compensation Bands (Confidential)" $Content["compensation-bands"]
# owner-only: no additional grants

$d = Get-OrCreate-Document $acme $bob "API Design Guidelines" $Content["api-design-guidelines"]
Grant-Permission $acme $d $alice "READ"

$d = Get-OrCreate-Document $acme $erin "Customer Support Playbook" $Content["customer-support-playbook"]
Grant-Permission $acme $d $carol "READ"

$d = Get-OrCreate-Document $acme $alice "Security Incident Postmortem" $Content["security-incident-postmortem"]
Grant-Permission $acme $d $acmeEng "READ"

Write-Host "`n=== Globex Corp ===" -ForegroundColor Cyan
$globex = Get-OrCreate-Tenant "Globex Corp"
$frank = Get-OrCreate-Principal $globex "USER" "frank@globex.example" "Frank (Backend Lead)"
$grace = Get-OrCreate-Principal $globex "USER" "grace@globex.example" "Grace (Backend Engineer)"
$heidi = Get-OrCreate-Principal $globex "USER" "heidi@globex.example" "Heidi (Legal Counsel)"
$ivan  = Get-OrCreate-Principal $globex "USER" "ivan@globex.example"  "Ivan (Sales Director)"
$judy  = Get-OrCreate-Principal $globex "USER" "judy@globex.example"  "Judy (Marketing Lead)"
$globexBackend = Get-OrCreate-Principal $globex "GROUP" "backend-team" "Backend Team"
Add-GroupMember $globex $globexBackend $frank
Add-GroupMember $globex $globexBackend $grace

$d = Get-OrCreate-Document $globex $frank "Backend Service SLAs" $Content["backend-service-slas"]
# owner-only: no additional grants

$d = Get-OrCreate-Document $globex $frank "Infrastructure Migration Plan" $Content["infrastructure-migration-plan"]
Grant-Permission $globex $d $globexBackend "READ"
Grant-Permission $globex $d $grace "DENY"   # group grants READ, but Grace is explicitly denied - deny wins

$d = Get-OrCreate-Document $globex $heidi "Legal Contract Templates" $Content["legal-contract-templates"]
Grant-Permission $globex $d $ivan "READ"

$d = Get-OrCreate-Document $globex $ivan "Sales Playbook 2026" $Content["sales-playbook-2026"]
# owner-only: no additional grants

$d = Get-OrCreate-Document $globex $judy "Marketing Campaign Brief" $Content["marketing-campaign-brief"]
Grant-Permission $globex $d $ivan "READ"

$d = Get-OrCreate-Document $globex $heidi "Vendor NDA Repository" $Content["vendor-nda-repository"]
# owner-only: no additional grants

$d = Get-OrCreate-Document $globex $grace "Backend Architecture Decisions" $Content["backend-architecture-decisions"]
Grant-Permission $globex $d $globexBackend "READ"

$d = Get-OrCreate-Document $globex $heidi "Partnership Agreement Draft" $Content["partnership-agreement-draft"]
Grant-Permission $globex $d $judy "READ"
Grant-Permission $globex $d $ivan "READ"

Write-Host "`n=== Initech ===" -ForegroundColor Cyan
$initech = Get-OrCreate-Tenant "Initech"
$kyle  = Get-OrCreate-Principal $initech "USER" "kyle@initech.example"  "Kyle (DevOps Lead)"
$laura = Get-OrCreate-Principal $initech "USER" "laura@initech.example" "Laura (DevOps Engineer)"
$mike  = Get-OrCreate-Principal $initech "USER" "mike@initech.example"  "Mike (CTO)"
$nina  = Get-OrCreate-Principal $initech "USER" "nina@initech.example"  "Nina (HR Director)"
$oscar = Get-OrCreate-Principal $initech "USER" "oscar@initech.example" "Oscar (Support Engineer)"
$initechDevOps = Get-OrCreate-Principal $initech "GROUP" "devops-team" "DevOps Team"
Add-GroupMember $initech $initechDevOps $kyle
Add-GroupMember $initech $initechDevOps $laura

$d = Get-OrCreate-Document $initech $kyle "Infrastructure Runbook" $Content["infrastructure-runbook"]
# owner-only: no additional grants

$d = Get-OrCreate-Document $initech $kyle "Disaster Recovery Plan" $Content["disaster-recovery-plan"]
Grant-Permission $initech $d $initechDevOps "READ"
Grant-Permission $initech $d $laura "DENY"   # group grants READ, but Laura is explicitly denied - deny wins

$d = Get-OrCreate-Document $initech $mike "Executive Strategy Memo" $Content["executive-strategy-memo"]
Grant-Permission $initech $d $nina "READ"

$d = Get-OrCreate-Document $initech $nina "Employee Exit Procedures" $Content["employee-exit-procedures"]
# owner-only: no additional grants

$d = Get-OrCreate-Document $initech $oscar "Support Escalation Guide" $Content["support-escalation-guide"]
Grant-Permission $initech $d $kyle "READ"

$d = Get-OrCreate-Document $initech $laura "Cloud Cost Optimization Report" $Content["cloud-cost-optimization-report"]
Grant-Permission $initech $d $initechDevOps "READ"

$d = Get-OrCreate-Document $initech $nina "HR Policy Updates 2026" $Content["hr-policy-updates-2026"]
Grant-Permission $initech $d $mike "READ"

$d = Get-OrCreate-Document $initech $kyle "On-call Rotation Schedule" $Content["oncall-rotation-schedule"]
Grant-Permission $initech $d $initechDevOps "READ"

Write-Host "`nDone: $script:created entities created, $script:reused already existed (re-run is safe)." -ForegroundColor Cyan
Write-Host "Newly uploaded documents embed asynchronously via Bedrock Titan; they reach EMBEDDED within a few seconds. Re-run this script to see updated statuses." -ForegroundColor Yellow
