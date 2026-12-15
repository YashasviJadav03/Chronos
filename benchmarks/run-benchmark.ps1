param(
  [int]$Concurrency = 20,
  [int]$TotalRequests = 300,
  [string]$BaseUrl = "http://localhost:8080"
)

$ErrorActionPreference = "Stop"

# Ensure order v1 definition is seeded
Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/demo/seed-order" | Out-Null

# Warmup
for ($i = 0; $i -lt 20; $i++) {
  $k = "warmup-$i-$([Guid]::NewGuid())"
  Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/runs" `
    -Headers @{ "Idempotency-Key" = $k } `
    -ContentType "application/json" `
    -Body (@{ definitionName = "order"; definitionVersion = 1; input = @{ orderId = $k } } | ConvertTo-Json) | Out-Null
}

$sw = [System.Diagnostics.Stopwatch]::StartNew()
$perWorker = [Math]::Ceiling($TotalRequests / $Concurrency)
$jobs = @()

for ($w = 0; $w -lt $Concurrency; $w++) {
  $jobs += Start-Job -ScriptBlock {
    param($url, $count, $workerIdx)
    $latencies = @()
    $errors = 0
    for ($j = 0; $j -lt $count; $j++) {
      $k = "bench-$workerIdx-$j-$([Guid]::NewGuid())"
      $body = (@{ definitionName = "order"; definitionVersion = 1; input = @{ orderId = $k } } | ConvertTo-Json)
      $t0 = [System.Diagnostics.Stopwatch]::StartNew()
      try {
        $resp = Invoke-WebRequest -Method Post -Uri "$url/api/v1/runs" `
          -Headers @{ "Idempotency-Key" = $k } `
          -ContentType "application/json" `
          -Body $body `
          -UseBasicParsing
        if ($resp.StatusCode -ne 202) { $errors++ }
      } catch {
        $errors++
      }
      $t0.Stop()
      $latencies += $t0.Elapsed.TotalMilliseconds
    }
    return @{ latencies = $latencies; errors = $errors }
  } -ArgumentList $BaseUrl, $perWorker, $w
}

$results = $jobs | Wait-Job | Receive-Job
$jobs | Remove-Job
$sw.Stop()

$allLat = @()
$totalErr = 0
foreach ($r in $results) {
  $allLat += $r.latencies
  $totalErr += $r.errors
}
$sorted = $allLat | Sort-Object
$n = $sorted.Count
$p50 = [Math]::Round($sorted[[Math]::Floor($n * 0.50)], 2)
$p95 = [Math]::Round($sorted[[Math]::Floor($n * 0.95)], 2)
$p99 = [Math]::Round($sorted[[Math]::Floor($n * 0.99)], 2)
$rps = [Math]::Round($n / $sw.Elapsed.TotalSeconds, 2)

$summary = [ordered]@{
  timestampUtc = (Get-Date).ToUniversalTime().ToString("o")
  concurrency = $Concurrency
  totalRequests = $n
  errors = $totalErr
  durationSeconds = [Math]::Round($sw.Elapsed.TotalSeconds, 2)
  throughputRps = $rps
  p50Ms = $p50
  p95Ms = $p95
  p99Ms = $p99
}

$outPath = "d:\Chronos\benchmarks\latest-results.json"
$summary | ConvertTo-Json -Depth 4 | Set-Content -Path $outPath
$summary | ConvertTo-Json -Depth 4
