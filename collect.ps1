param(
  [string]$Scen    = "product-catalog-failure",
  [int]$Minutes    = 5,
  [int]$Depth      = 100,
  [string]$Base    = "http://localhost:8080/jaeger/ui/api"
)

$nowUtc  = (Get-Date).ToUniversalTime()
$fromUtc = $nowUtc.AddMinutes(-$Minutes)
$fmt     = "yyyy-MM-ddTHH:mm:ss.fffZ"
$qFrom   = [uri]::EscapeDataString($fromUtc.ToString($fmt))
$qTo     = [uri]::EscapeDataString($nowUtc.AddMinutes(1).ToString($fmt))
$fromDto = [DateTimeOffset]$fromUtc

$dir = "scenarios\$Scen\logs"
New-Item -ItemType Directory -Force -Path $dir | Out-Null
Get-ChildItem $dir -Filter *.log -ErrorAction SilentlyContinue | Remove-Item

# 1. services
$sv = Invoke-RestMethod "$Base/v3/services" -TimeoutSec 30
$all = if ($sv.services) { $sv.services } else { $sv.data }
$services = $all | Where-Object { $_ -notin @("jaeger","load-generator","jaeger-all-in-one") }
"Services: $($services -join ', ')"

# 2. trace ids per service
$ids = New-Object System.Collections.Generic.HashSet[string]
foreach ($svc in $services) {
  $u = "$Base/v3/trace-summaries?query.serviceName=$svc&query.startTimeMin=$qFrom&query.startTimeMax=$qTo&query.searchDepth=$Depth"
  try {
    $raw = (Invoke-WebRequest -UseBasicParsing $u -TimeoutSec 60).Content
    foreach ($m in [regex]::Matches($raw, '"trace_?[iI][dD]"\s*:\s*"([0-9a-fA-F]{16,32})"')) {
      [void]$ids.Add($m.Groups[1].Value)
    }
  } catch { Write-Warning "$svc summaries: $($_.Exception.Message)" }
}
"Unique traces found: $($ids.Count)"
if ($ids.Count -eq 0) { throw "No trace ids found. Run step 1 and send me the trace-summaries output." }

# 3. fetch each trace, keep error spans
$lines = @{}
foreach ($s in $services) { $lines[$s] = New-Object System.Collections.ArrayList }
$i = 0
foreach ($id in $ids) {
  $i++
  if ($i % 25 -eq 0) { "  fetched $i / $($ids.Count)" }
  try { $t = Invoke-RestMethod "$Base/traces/$id" -TimeoutSec 60 } catch { Write-Warning "trace ${id}: $($_.Exception.Message)"; continue }
  $trace = $t.data | Select-Object -First 1
  if (-not $trace -or -not $trace.spans) { Write-Warning "trace ${id}: unexpected format"; continue }

  $byId = @{}
  foreach ($sp in $trace.spans) { $byId[$sp.spanID] = $sp }

  foreach ($sp in $trace.spans) {
    $startDto = [DateTimeOffset]::FromUnixTimeMilliseconds([long]($sp.startTime / 1000))
    if ($startDto -lt $fromDto) { continue }

    $tags = @{}
    foreach ($tg in $sp.tags) { $tags[$tg.key] = "$($tg.value)" }
    if (-not (($tags["error"] -eq "true") -or ($tags["otel.status_code"] -eq "ERROR"))) { continue }

    $logMsgs = @()
    foreach ($lg in $sp.logs) { foreach ($f in $lg.fields) {
      if ($f.key -in @("exception.message","message","event","error.message")) { $logMsgs += "$($f.value)" }
    } }

    $owner  = $trace.processes.($sp.processID).serviceName
    $parent = ""
    if ($sp.references.Count -gt 0) {
      $p = $byId[$sp.references[0].spanID]
      if ($p) { $parent = $trace.processes.($p.processID).serviceName }
    }

    $msg = @($tags["otel.status_description"], $tags["exception.message"], $tags["http.status_code"],
             $tags["rpc.grpc.status_code"], ($logMsgs -join "; ")) | Where-Object { $_ } | Select-Object -Unique
    $line = "$($startDto.ToString('o')) ERROR service=$owner op=$($sp.operationName) calledBy=$parent msg=$($msg -join ' | ')"

    if (-not $lines.ContainsKey($owner)) { $lines[$owner] = New-Object System.Collections.ArrayList }
    [void]$lines[$owner].Add($line)
  }
}

# 4. write files
$utf8 = New-Object System.Text.UTF8Encoding($false)
foreach ($svc in $lines.Keys) {
  $content = if ($lines[$svc].Count -gt 0) { $lines[$svc] } else { @("-- no problematic spans in window --") }
  [System.IO.File]::WriteAllLines("$PWD\$dir\$svc.log", [string[]]$content, $utf8)
}

Get-ChildItem $dir | ForEach-Object {
  $n = (Select-String -Path $_.FullName -Pattern " ERROR " -SimpleMatch).Count
  "{0,-24} error spans: {1}" -f $_.Name, $n
}