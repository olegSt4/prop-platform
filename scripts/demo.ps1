#requires -Version 7.0
<#
.SYNOPSIS
Runs all PROP acceptance cases or one named case against the demo deployment.
.EXAMPLE
pwsh -File scripts/demo.ps1 -Scenario E08
#>
[CmdletBinding()]
param(
    [Parameter(Position=0)]
    [ValidateSet('all','E01','E02','E03','E04','E05','E06','E07','E08','E09','E10')]
    [string]$Scenario = 'all',
    [string]$Gateway = ($env:PROP_DEMO_GATEWAY_URL ?? 'http://127.0.0.1:18080'),
    [string]$Kubernetes = ($env:PROP_DEMO_KUBERNETES_URL ?? 'http://127.0.0.1:18081'),
    [string]$Prometheus = ($env:PROP_DEMO_PROMETHEUS_URL ?? 'http://127.0.0.1:18082'),
    [string]$ModelRegistry = ($env:PROP_DEMO_MODEL_REGISTRY_URL ?? 'http://127.0.0.1:18083'),
    [ValidateRange(1,99999)][int]$Timeout = 60,
    [ValidateRange(1,99999)][int]$HttpTimeout = 8,
    [ValidateRange(1,99999)][int]$Poll = 1,
    [string]$EvidenceDir = (Join-Path $PSScriptRoot '../docs/evidence')
)
$ErrorActionPreference = 'Stop'
foreach ($base in @($Gateway,$Kubernetes,$Prometheus,$ModelRegistry)) {
    if ($base -notmatch '^https?://[^/@?#]+(/[^@?#]*)?$') {
        Write-Error 'Base URL must be HTTP(S) without credentials, query, or fragment.' -ErrorAction Continue
        exit 2
    }
}
$cases = Get-Content (Join-Path $PSScriptRoot 'demo-cases.json') -Raw | ConvertFrom-Json -AsHashtable
$suffix = [guid]::NewGuid().ToString('N').Substring(0,8)
$out = Join-Path $EvidenceDir "m8-powershell-$([DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ'))-$suffix"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$trace = Join-Path $out 'http.jsonl'
Write-Host "Evidence $out"
$current = $null
$phase = 'setup'
$rows = @{}
$suiteError = $null
$exitCode = 0

function Assert($Condition, [string]$Message) {
    if (!$Condition) { throw $Message }
}
function Format-Json($Value) { ConvertTo-Json -InputObject $Value -Depth 80 -Compress }
function Canonical($Value) {
    if ($Value -is [System.Collections.IDictionary]) {
        $ordered = [ordered]@{}
        foreach ($key in ($Value.Keys | Sort-Object -CaseSensitive)) { $ordered[$key] = Canonical $Value[$key] }
        return $ordered
    }
    if ($Value -is [array]) {
        return ,@($Value | ForEach-Object { Canonical $_ })
    }
    if ($Value -is [long] -or $Value -is [int] -or $Value -is [double] -or $Value -is [decimal]) {
        return ,([double]$Value)
    }
    return ,$Value
}
function Same($Left, $Right) {
    (Format-Json (Canonical $Left)) -ceq (Format-Json (Canonical $Right))
}
function Send-Request([string]$Method, [string]$Base, [string]$Path, [int[]]$Expected,
                      $Data = $null, [bool]$Record = $true, [int]$Limit = $HttpTimeout) {
    $options = @{
        Uri = $Base.TrimEnd('/') + $Path
        Method = $Method
        TimeoutSec = $Limit
        MaximumRedirection = 0
        SkipHttpErrorCheck = $true
        Headers = @{ Accept = 'application/json' }
    }
    if ($null -ne $Data) {
        $options.ContentType = 'application/json'
        $options.Body = Format-Json $Data
    }
    try { $http = Invoke-WebRequest @options }
    catch { throw "$Method $Path transport failure; check deployment before retrying" }
    $script:status = [int]$http.StatusCode
    $script:body = $null
    if ($http.Content) {
        $content = if ($http.Content -is [byte[]]) { [Text.Encoding]::UTF8.GetString($http.Content) } else { $http.Content }
        try { $script:body = ConvertFrom-Json -InputObject $content -AsHashtable -Depth 80 -NoEnumerate }
        catch { throw "$Method $Path invalid JSON" }
    }
    if ($Record) {
        $entry = @{ case = $(if ($current) { $current.id } else { 'SETUP' }); phase = $phase
                    method = $Method; path = $Path; status = $status; request = $Data; response = $body }
        Add-Content -Path $trace -Value (Format-Json $entry) -Encoding utf8
    }
    Assert ($status -in $Expected) "$Method $Path returned HTTP $status, expected $Expected"
}
function Read-State {
    Send-Request GET $Kubernetes '/stub/v1/clusters/demo-cluster/deployments/shop/order-service' 200
    Assert ($body.namespace -ceq 'shop' -and $body.deploymentName -ceq 'order-service' -and
            $body.applicationName -ceq 'online-store' -and $null -ne $body.desiredReplicas -and
            $null -ne $body.readyReplicas) 'Invalid Kubernetes state'
    return @{ desired = $body.desiredReplicas; ready = $body.readyReplicas }
}
function Assert-Idle {
    Send-Request GET $Gateway '/api/v1/operations' 200 $null $false
    Assert ($body -is [array] -and !($body | Where-Object status -eq 'ACTIVE')) 'An operation is active'
    Send-Request GET $Gateway '/api/v1/plans' 200 $null $false
    Assert ($body -is [array]) 'Plan list missing'
    foreach ($item in $body) {
        Assert ($item.status -ne 'EXECUTING' -and ($item.status -ne 'PLANNED' -or
            ($item.expiresAt -and [DateTimeOffset]$item.expiresAt -lt [DateTimeOffset]::UtcNow))) 'A plan is in flight'
    }
}
function Configure-Policy($Settings) {
    Assert-Idle
    Send-Request GET $Gateway "/api/v1/policies/$workload" @(200,404)
    if ($status -eq 404) {
        Assert ($body.code -ceq 'NOT_FOUND') 'Unexpected missing-policy response'
        Send-Request POST $Gateway '/api/v1/policies' @(201,409) @{workloadId=$workload; settings=$Settings}
        if ($status -eq 409) {
            Assert ($body.code -ceq 'ALREADY_EXISTS') 'Unexpected policy conflict'
            Send-Request PUT $Gateway "/api/v1/policies/$workload" 200 $Settings
        }
    } else { Send-Request PUT $Gateway "/api/v1/policies/$workload" 200 $Settings }
    Assert ($body.workloadId -ceq $workload -and $body.policyId -and (Same $body.settings $Settings)) 'Policy mismatch'
    $current.policy = $body
    Write-Host "  Policy $(Format-Json $body)"
}
function Configure-State($Wanted, [bool]$Failure) {
    Assert-Idle
    Send-Request PUT $Kubernetes '/stub/v1/fixtures' 204 @{
        clusterRef='demo-cluster'; namespace='shop'; deploymentName='order-service'
        desiredReplicas=$Wanted.desired; readyReplicas=$Wanted.ready; readinessDelaySeconds=3; failReadiness=$Failure
    }
    $current.initial = Read-State
    Assert (Same $current.initial $Wanted) 'Initial replica state mismatch'
    Write-Host "  Initial desired/ready $(Format-Json $current.initial)"
}
function Configure-Metrics($Spec) {
    $current.fixture = @{
        clusterRef='demo-cluster'; namespace='shop'; deploymentName='order-service'; rps=$Spec.rps
        cpuPercent=@(30,40,50,60,70); networkBytesPerSecond=@(10000,12000,14000,16000,18000)
        sampleAgeSeconds=$Spec.age; spacingSeconds=60
    }
    Send-Request PUT $Prometheus '/stub/v1/fixtures' 204 $current.fixture
    Write-Host "  Metric fixture $(Format-Json $current.fixture)"
}
function Run-Forecast($Expected) {
    $current.forecast = $current.plan = $current.operation = $current.final = $null
    Send-Request POST $Gateway '/api/v1/forecasts/generate' $Expected.http @{workloadId=$workload}
    $current.forecast = $forecast = $body
    Write-Host "  Forecast $(Format-Json $forecast)"
    $corr = $forecast.correlationId
    Assert ($corr -is [string] -and $corr.Length -gt 0) 'Missing correlation ID'
    if ($Expected.http -eq 422) {
        Assert ($forecast.status -eq 422 -and $forecast.code -ceq $Expected.reason -and
                !$forecast.Contains('forecastId')) 'Stale telemetry contract mismatch'
    } else {
        $delta = [Math]::Abs([double]$forecast.predictedRps - $Expected.predictedRps)
        Assert ($forecast.status -ceq 'PUBLISHED' -and $forecast.workloadId -ceq $workload -and
                $forecast.forecastId -and $null -ne $forecast.predictedRps -and
                $delta -le 1e-9 * [Math]::Max(1,$Expected.predictedRps)) 'Unexpected forecast'
    }
    $timer = [Diagnostics.Stopwatch]::StartNew()
    $last = ''
    while ($true) {
        $remaining = $Timeout - $timer.Elapsed.TotalSeconds
        Assert ($remaining -gt 0) 'Timed out waiting for plan evidence'
        $limit = [Math]::Max(1,[Math]::Min($HttpTimeout,[Math]::Ceiling($remaining)))
        Send-Request GET $Gateway "/api/v1/plans?correlationId=$corr" 200 $null $true $limit
        Assert ($body -is [array] -and $body.Count -le 1) 'Invalid correlated plan list'
        if ($Expected.http -eq 422) {
            Assert ($body.Count -eq 0) 'Stale request created a plan'
            if ($timer.Elapsed.TotalSeconds -ge 2) { break }
        } else {
            $planStatus = if ($body.Count) { $body[0].status } else { 'PENDING' }
            if ($planStatus -ne $last) { Write-Host "  Plan status $planStatus"; $last = $planStatus }
            if ($planStatus -cin @('COMPLETED','FAILED','NO_ACTION','REJECTED','EXPIRED')) { break }
            Assert ($planStatus -cin @('PLANNED','EXECUTING','PENDING')) 'Unexpected plan status'
        }
        Start-Sleep -Seconds ([Math]::Min($Poll,$remaining))
    }
    if ($Expected.http -eq 422) {
        Send-Request GET $Gateway "/api/v1/operations?workloadId=$workload" 200 $null $false
        Assert ($body -is [array] -and !($body | Where-Object correlationId -CEQ $corr)) 'Stale request created an operation'
    } else {
        $terminal = $body[0]
        $planId = $terminal.planId
        Assert $planId 'Missing plan ID'
        Send-Request GET $Gateway "/api/v1/plans/$planId" 200
        $current.plan = $plan = $body
        $expectedState = @{desiredReplicas=$current.initial.desired;readyReplicas=$current.initial.ready}
        $publication = if ($Expected.operationStatus) { 'CONFIRMED' } else { 'NOT_SENT' }
        Assert ((Same $plan $terminal) -and $plan.correlationId -ceq $corr -and $plan.forecast.correlationId -ceq $corr -and
            $plan.forecast.forecastId -ceq $forecast.forecastId -and (Same $plan.forecast.workload $identity) -and
            (Same $plan.policy $current.policy) -and (Same $plan.expectedState $expectedState) -and
            $plan.status -ceq $Expected.planStatus -and $plan.reason -ceq $Expected.reason -and
            $plan.decision -ceq $Expected.decision -and $plan.targetReplicas -eq $Expected.target -and
            (Same $plan.warnings $Expected.warnings) -and $plan.publicationState -ceq $publication) 'Plan snapshot or decision mismatch'
        Write-Host "  Decision $($plan.planId) $($plan.decision) target $($plan.targetReplicas) $($plan.status) $($plan.reason)"
        Send-Request GET $Gateway "/api/v1/operations?planId=$planId&workloadId=$workload" 200
        if ($Expected.operationStatus) {
            Assert ($body -is [array] -and $body.Count -eq 1) 'Missing or duplicate operation'
            $operation = $body[0]
            $current.operation = $operation
            $observed = @{desiredReplicas=$Expected.final.desired;readyReplicas=$Expected.final.ready}
            Assert ($operation.operationId -and $operation.planId -ceq $planId -and $operation.correlationId -ceq $corr -and
                (Same $operation.workload $identity) -and $operation.status -ceq $Expected.operationStatus -and
                $operation.reason -ceq $Expected.reason -and $operation.targetReplicas -eq $Expected.target -and
                $operation.completedAt -eq $plan.completedAt -and (Same $operation.observedState $observed)) 'Operation evidence mismatch'
            Send-Request GET $Gateway "/api/v1/operations/$($operation.operationId)" 200
            Assert (Same $body $operation) 'Operation lookup mismatch'
            Write-Host "  Operation $($operation.operationId) $($operation.status) $($operation.reason) $(Format-Json $operation.observedState)"
        } else { Assert ($body -is [array] -and $body.Count -eq 0) 'Unexpected operation' }
    }
    $current.final = Read-State
    Assert (Same $current.final $Expected.final) 'Wrong final replica counts'
    Send-Request GET $Gateway "/api/v1/workloads/$workload" 200
    Assert ((Same $body.identity $identity) -and $body.authorized -and
        (Same $body.state @{desiredReplicas=$current.final.desired;readyReplicas=$current.final.ready})) 'Infrastructure and stub disagree'
    Write-Host "  Final desired/ready $(Format-Json $current.final)"
}
function Wait-OutCooldown {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    while ($true) {
        Assert-Idle
        Send-Request GET $Gateway "/api/v1/operations?workloadId=$workload" 200 $null $false
        Assert ($body -is [array]) 'Operation list missing'
        $latest = $body | Where-Object status -CEQ 'COMPLETED' |
            ForEach-Object { [DateTimeOffset]$_.completedAt } | Sort-Object -Descending | Select-Object -First 1
        if (!$latest -or [DateTimeOffset]::UtcNow -ge $latest.AddSeconds(60)) { return }
        Assert ($timer.Elapsed.TotalSeconds -lt 61 + $Timeout) 'Prior cooldown did not elapse'
        Start-Sleep -Seconds $Poll
    }
}

try {
    Send-Request GET $Gateway '/actuator/health' 200
    Assert ($body.status -ceq 'UP') 'Gateway is unhealthy'
    Send-Request POST $Gateway '/api/v1/clusters' @(201,409) @{clusterRef='demo-cluster';name='Demo cluster'}
    if ($status -eq 409) {
        Assert ($body.code -ceq 'ALREADY_EXISTS') 'Unexpected registration conflict'
        Send-Request GET $Gateway '/api/v1/clusters' 200
        $matchesCluster = @($body | Where-Object clusterRef -CEQ 'demo-cluster')
        Assert ($matchesCluster.Count -eq 1) 'Cannot discover existing cluster'
        $cluster = $matchesCluster[0]
    } else { $cluster = $body }
    Assert ($cluster.clusterId -and $cluster.name -ceq 'Demo cluster' -and $cluster.clusterRef -ceq 'demo-cluster') 'Cluster identity missing'
    Send-Request GET $Gateway "/api/v1/workloads?clusterId=$($cluster.clusterId)" 200
    $shop = @($body | Where-Object { $_.identity.namespace -ceq 'shop' })
    $names = @($shop.identity.deploymentName | Sort-Object)
    Assert (Same $names @('inventory-service','order-service','payment-service')) 'Invalid workload discovery'
    $identity = ($shop | Where-Object { $_.identity.deploymentName -ceq 'order-service' }).identity
    $workload = $identity.workloadId
    Assert ($workload -and $identity.applicationId -and $identity.clusterId -ceq $cluster.clusterId -and
        $identity.clusterRef -ceq 'demo-cluster') 'Workload identity missing'
    Send-Request GET $Gateway "/api/v1/applications/$($identity.applicationId)/topology" 200
    $topology = $body
    $targets = @($topology.edges | Where-Object sourceWorkloadId -CEQ $workload | ForEach-Object {
        $id = $_.targetWorkloadId
        ($topology.workloads | Where-Object workloadId -CEQ $id).deploymentName
    } | Sort-Object)
    $listed = $topology.workloads | Where-Object workloadId -CEQ $workload
    Assert ($topology.applicationId -ceq $identity.applicationId -and (Same $listed $identity) -and
        (Same $targets @('inventory-service','payment-service'))) 'Topology mismatch'
    Send-Request GET $ModelRegistry '/stub/v1/models/active' 200
    Assert (Same $body @{modelId='linear-trend-model';version='1.0.0';type='LINEAR_TREND';
        parameters=@{windowSize=5;forecastHorizonSeconds=60}}) 'Active model mismatch'

    foreach ($spec in $cases | Where-Object { $Scenario -eq 'all' -or $_.id -eq $Scenario }) {
        $caseTimer = [Diagnostics.Stopwatch]::StartNew()
        $phase = 'case'
        $current = @{id=$spec.id;result='FAIL';expected=$spec.expected;initial=$null;final=$null;error=$null
                     fixture=$null;policy=$null;forecast=$null;plan=$null;operation=$null;prerequisite=$null}
        $rows[$spec.id] = $current
        Write-Host "`n$($spec.id) $($spec.description)"
        if ($spec.id -ceq 'E08') { Write-Host '  Waiting for any prior cooldown to elapse'; Wait-OutCooldown }
        Configure-Policy @{minReplicas=1;maxReplicas=10;maxRpsPerReplica=100;cooldownSeconds=$spec.cooldown;enabled=$spec.enabled}
        if ($spec.id -ceq 'E08') {
            $phase = 'cooldown-prerequisite'
            $prereq = $cases | Where-Object id -CEQ 'E02'
            Configure-State $prereq.initial $false
            Configure-Metrics $prereq
            Run-Forecast $prereq.expected
            $current.prerequisite = @{forecast=$current.forecast;plan=$current.plan;operation=$current.operation}
            $current.initial = $current.final
            $latest = [DateTimeOffset]$current.operation.completedAt
            $phase = 'case'
        } else { Configure-State $spec.initial $spec.failReadiness }
        Configure-Metrics $spec
        if ($spec.id -ceq 'E08') { Assert ([DateTimeOffset]::UtcNow -lt $latest.AddSeconds(59)) 'E08 prerequisite is too old' }
        Run-Forecast $spec.expected
        $current.result = 'PASS'
        $current.durationMs = $caseTimer.ElapsedMilliseconds
        Write-Host "$($current.id) PASS ($($current.durationMs) ms)"
    }
} catch {
    $suiteError = $_.Exception.Message
    $exitCode = 1
    if ($null -ne $current -and $current.result -ne 'PASS') {
        $current.error = $suiteError
        $current.durationMs = $caseTimer.ElapsedMilliseconds
        Write-Host "$($current.id) FAIL ($($current.durationMs) ms)"
    }
    Write-Error $suiteError -ErrorAction Continue
}
$report = @{
    result = $(if ($exitCode) { 'FAIL' } else { 'PASS' }); selection = $Scenario; error = $suiteError
    scenarios = @($cases | ForEach-Object {
        if ($rows.ContainsKey($_.id)) { $rows[$_.id] }
        else { @{id=$_.id;result='NOT RUN';expected=$_.expected} }
    })
}
Format-Json $report | Set-Content -Path (Join-Path $out 'results.json') -Encoding utf8
$summary = @('# PROP acceptance results','',"Overall **$($report.result)**",'',
    '| Case | Result | Expected | Observed | Initial → final | ms |','|---|---|---|---|---|---:|')
foreach ($row in $report.scenarios) {
    $expect = $row.expected.planStatus ?? $row.expected.reason
    $seen = $row.plan.status ?? $row.forecast.code ?? '—'
    $initial = if ($row.initial) { "$($row.initial.desired)/$($row.initial.ready)" } else { '—' }
    $final = if ($row.final) { "$($row.final.desired)/$($row.final.ready)" } else { '—' }
    $summary += "| $($row.id) | $($row.result) | $expect | $seen | $initial → $final | $($row.durationMs) |"
}
$summary += '', 'Request and response evidence is in http.jsonl. IDs and fixtures are in results.json.'
$summary | Set-Content -Path (Join-Path $out 'summary.md') -Encoding utf8
exit $exitCode
