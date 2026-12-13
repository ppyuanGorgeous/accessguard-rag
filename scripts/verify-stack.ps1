<#
.SYNOPSIS
Proves the local docker-compose stack is functionally usable, not merely running.

Checks, in order:
  1. every compose service reports healthy
  2. Postgres answers a real query
  3. Kafka can create, list, and delete a topic
  4. OpenSearch cluster is green/yellow AND the k-NN plugin is loaded

.EXAMPLE
.\scripts\verify-stack.ps1
Run from the repository root after `docker compose up -d --wait`.
#>

$script:failed = $false

function Step([string]$Name, [scriptblock]$Action) {
    try {
        & $Action | Out-Null
        Write-Host "[PASS] $Name" -ForegroundColor Green
    }
    catch {
        $script:failed = $true
        Write-Host "[FAIL] $Name" -ForegroundColor Red
        Write-Host "       $($_.Exception.Message)" -ForegroundColor Red
    }
}

Step "All compose services healthy" {
    $services = docker compose ps --format json | ForEach-Object { $_ | ConvertFrom-Json }
    if ($LASTEXITCODE -ne 0) { throw "docker compose ps failed - is the stack up?" }
    if (-not $services) { throw "no services running - run: docker compose up -d --wait" }
    $unhealthy = @($services | Where-Object { $_.Health -ne "healthy" })
    if ($unhealthy.Count -gt 0) {
        throw "not healthy: $(($unhealthy | ForEach-Object { $_.Service }) -join ', ')"
    }
}

Step "Postgres answers SELECT 1" {
    $result = docker compose exec -T postgres psql -U accessguard -d accessguard -tAc "SELECT 1"
    if ($LASTEXITCODE -ne 0 -or "$result".Trim() -ne "1") { throw "unexpected result: $result" }
}

Step "Kafka topic create/list/delete round trip" {
    $kafkaTopics = "/opt/kafka/bin/kafka-topics.sh"
    $topic = "stack-verify"
    docker compose exec -T kafka $kafkaTopics --bootstrap-server localhost:9092 --create --if-not-exists --topic $topic --partitions 1 --replication-factor 1
    if ($LASTEXITCODE -ne 0) { throw "topic creation failed" }
    $topics = docker compose exec -T kafka $kafkaTopics --bootstrap-server localhost:9092 --list
    if ($LASTEXITCODE -ne 0 -or $topics -notcontains $topic) { throw "topic '$topic' not found in list: $topics" }
    docker compose exec -T kafka $kafkaTopics --bootstrap-server localhost:9092 --delete --topic $topic
    if ($LASTEXITCODE -ne 0) { throw "topic deletion failed" }
}

Step "LocalStack S3 put/get/delete round trip" {
    docker compose exec -T localstack sh -c "echo stack-verify | awslocal s3 cp - s3://accessguard-documents/stack-verify.txt"
    if ($LASTEXITCODE -ne 0) { throw "S3 put failed - is the accessguard-documents bucket missing?" }
    $content = docker compose exec -T localstack awslocal s3 cp s3://accessguard-documents/stack-verify.txt -
    if ($LASTEXITCODE -ne 0 -or "$content".Trim() -ne "stack-verify") { throw "S3 get returned unexpected content: $content" }
    docker compose exec -T localstack awslocal s3 rm s3://accessguard-documents/stack-verify.txt
    if ($LASTEXITCODE -ne 0) { throw "S3 delete failed" }
}

Step "OpenSearch cluster health green/yellow" {
    $health = Invoke-RestMethod -Uri "http://localhost:9200/_cluster/health" -TimeoutSec 10
    if ($health.status -notin @("green", "yellow")) { throw "cluster status is '$($health.status)'" }
}

Step "OpenSearch k-NN plugin loaded" {
    $plugins = Invoke-RestMethod -Uri "http://localhost:9200/_cat/plugins?format=json" -TimeoutSec 10
    if (-not ($plugins | Where-Object { $_.component -eq "opensearch-knn" })) {
        throw "opensearch-knn not present; plugins: $(($plugins | ForEach-Object { $_.component }) -join ', ')"
    }
}

if ($script:failed) {
    Write-Host "`nStack verification FAILED" -ForegroundColor Red
    exit 1
}
Write-Host "`nStack verification passed - all services functionally healthy" -ForegroundColor Green
exit 0
