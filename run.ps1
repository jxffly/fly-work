param([switch]$Smoke, [int]$HttpPort, [int]$MemberPort, [int]$BasePort, [switch]$Failover)
$ErrorActionPreference='Stop'
if ($Failover) { $Smoke=$true }
Push-Location $PSScriptRoot
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { (Get-Command java.exe).Source }
$processes=@{}
$originalAdmin=$env:ADMIN_TOKEN
$originalOrder=$env:ORDER_TOKEN
$root=if ($Smoke) { "target/check-$([guid]::NewGuid())" } else { 'state' }
$overrides=$PSBoundParameters
$portFiles=@{}
$runId=[guid]::NewGuid().ToString('N')
function Assert-AccessLengths([string]$path, [string]$query, [bool]$chunked, [string]$expectedParams, [string]$expectedLengths) {
    $body=([char]10).ToString() + '{"orderId":9}'
    $request=[Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::Post,"$url${path}?$query")
    $request.Content=[Net.Http.StringContent]::new($body,[Text.Encoding]::UTF8,'application/json')
    $request.Headers.TransferEncodingChunked=$chunked
    $response=$null
    try {
        $response=$http.SendAsync($request).GetAwaiter().GetResult()
        $file="$root/logs/gateway/access.log"
        $pattern="|POST|$path|200|100400|"
        Wait-TradingCondition "access log $path" {
            Get-Content -Encoding UTF8 $file | Where-Object { $_.Contains($pattern) -and $_.Contains("|$expectedParams|$expectedLengths|") }
        }
        $line=Get-Content -Encoding UTF8 $file | Where-Object { $_.Contains($pattern) } | Select-Object -Last 1
        $columns=$line.Split('|')
        if ($columns.Length -ne 18 -or $columns[3] -ne 'INFO' -or
            "$($columns[13])|$($columns[14])|$($columns[15])|$($columns[16])" -cne "$expectedParams|$expectedLengths" -or
            [long]$columns[17] -ne $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult().LongLength -or $line.Contains('SECRET_TEST')) {
            throw "Incorrect access log for $path"
        }
    } finally {
        if ($response) { $response.Dispose() }
        $request.Dispose()
    }
}

function Start-TradingProcess([string]$name) {
    $portFiles[$name]="target/ports/$runId-$name-$([guid]::NewGuid()).port"
    $options=@('--add-opens=java.base/jdk.internal.misc=ALL-UNNAMED',"-Dportfile=$($portFiles[$name])",'-jar')
    $profile=if ($name -eq 'gateway') { 'gateway' } else { "node-$name" }
    if ($name -eq 'gateway') {
        $options+='gateway/target/gateway-1.0.0.jar'
        if ($overrides.ContainsKey('HttpPort')) { $options+="--server.port=$HttpPort" }
    } else {
        $options+='node/target/node-1.0.0.jar'
        if ($overrides.ContainsKey('MemberPort')) { $options+="--server.port=$($MemberPort+[int]$name)" }
        if ($Smoke) { $options+="--trading.node.directory=$root" }
    }
    if ($Smoke) {
        $profile+=',smoke'
        $options+="--logging.file.path=$root/logs"
    }
    $options+="--spring.profiles.active=$profile"
    if ($overrides.ContainsKey('BasePort')) { $options+="--trading.cluster.base-port=$BasePort" }
    try {
        if ($name -ne 'gateway') { $env:ORDER_TOKEN=$null }
        $processes[$name]=Start-Process -FilePath $java -ArgumentList $options -NoNewWindow -PassThru
    } finally { $env:ORDER_TOKEN=$orderKey }
}
function Stop-TradingProcess([string]$name) {
    $p=$processes[$name]
    if (!$p.HasExited) { $p.Kill(); $p.WaitForExit() }
    $processes.Remove($name)
}
function Wait-TradingCondition([string]$description,[scriptblock]$check) {
    $until=[datetime]::UtcNow.AddSeconds(60)
    do {
        foreach ($entry in $processes.GetEnumerator()) {
            if ($entry.Value.HasExited) { throw "$($entry.Key) exited. Check console and Log4j2 output" }
        }
        try { if (& $check) { return } } catch { $lastError=$_.Exception.Message }
        Start-Sleep -Milliseconds 500
    } while ([datetime]::UtcNow -lt $until)
    throw "Timeout waiting for $description. $lastError"
}
function Get-TradingUrl([string]$name) {
    $port=[int](Get-Content -LiteralPath $portFiles[$name] -Raw)
    if ($port -lt 1 -or $port -gt 65535) { throw "Waiting for $name to bind" }
    "http://127.0.0.1:$port"
}
function Read-TradingData($reply) {
    if ($reply.code -is [string] -or $reply.code -ne 0) { throw "Request failed: $($reply.code) $($reply.msg)" }
    $reply.data
}
function Get-TradingStatus {
    Read-TradingData (Invoke-RestMethod "$(Get-TradingUrl gateway)/cluster/status" -Headers $admin -TimeoutSec 7)
}
function Get-SnapshotFloor {
    $positions=foreach ($i in 0..2) {
        $list=@(Read-TradingData (Invoke-RestMethod "$(Get-TradingUrl "$i")/member/snapshots" -Headers $admin -TimeoutSec 3))
        if (!$list) { return 0 }
        $list[-1].position
    }
    ($positions | Measure-Object -Minimum).Minimum
}
function Submit-TradingOrder([int]$id,[int]$quantity=10) {
    $body=@{orderId=$id;memberId=1;symbolId=7;quantity=$quantity;price=1200;timestamp=1780000000000;
        side='BUY';orderType='LIMIT';timeInForce='GTC'} | ConvertTo-Json -Compress
    $http.PostAsync("$(Get-TradingUrl gateway)/orders",[Net.Http.StringContent]::new($body,[Text.Encoding]::UTF8,'application/json'))
}
function Assert-Cancellation([int]$id, [string]$expected) {
    $body=@{orderId=$id;memberId=1} | ConvertTo-Json -Compress
    $reply=Invoke-RestMethod "$(Get-TradingUrl gateway)/orders/cancel" -Method Post -ContentType application/json `
        -Headers @{Authorization="Bearer $orderKey"} -Body $body
    if ($reply.code -is [string] -or $reply.code -ne 0 -or $reply.data.result -ne $expected -or $reply.data.orderId -ne $id) { throw "Unexpected cancellation: $reply" }
}
function Assert-TradingReply($task,[int]$id,[string[]]$result,[int]$code=0) {
    $response=$task.GetAwaiter().GetResult()
    try {
        $body=$response.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
        if ($response.StatusCode -ne [Net.HttpStatusCode]::OK -or $body.code -is [string] -or $body.code -ne $code -or
            $body.data.correlationId -le 0 -or $body.data.orderId -ne $id -or $body.data.result -notin $result) { throw "Order $id failed: $body" }
    } finally { $response.Dispose() }
}
function Test-TradingFailover {
    $log="$root/logs/gateway/server.log"
    $initial=Select-String -Path $log -Pattern 'Connected to leader \d+ sessionId=(\d+)' | Select-Object -Last 1
    if (!$initial) { throw 'Missing initial cluster session' }
    $sessionId=$initial.Matches[0].Groups[1].Value
    $count=0
    foreach ($round in 1..2) {
        $oldLeader=(Get-TradingStatus).leaderId
        $ids=($count+1)..($count+64)
        $requests=@{}
        foreach ($id in $ids) { $requests[$id]=Submit-TradingOrder $id }
        # 在 HTTP 请求并发执行期间停掉本次演练启动的 Leader，再补一批选举期间的请求。
        Stop-TradingProcess "$oldLeader"
        foreach ($id in ($count+65)..($count+80)) { $requests[$id]=Submit-TradingOrder $id }
        $unknown=@{}
        foreach ($id in $requests.Keys) {
            $response=$requests[$id].GetAwaiter().GetResult()
            try {
                $reply=$response.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
                if (!$response.IsSuccessStatusCode) { throw "HTTP failure on order $id" }
                if ($reply.code -eq 99993) { $unknown[$id]=$true; continue }
                if ($reply.code -ne 0 -or $reply.data.orderId -ne $id -or $reply.data.result -ne 'CREATED') {
                    throw "Unexpected initial outcome for order $id"
                }
            } finally { $response.Dispose() }
        }
        Wait-TradingCondition 'new leader after concurrent submissions' { (Get-TradingStatus).leaderId -ne $oldLeader }
        $current=(Get-TradingStatus).leaderId
        $changes=@(Select-String -Path $log -Pattern "Leader changed sessionId=$sessionId termId=\d+ leaderId=$current$")
        $connects=@(Select-String -Path $log -Pattern 'Connected to leader ')
        if (!$changes.Count -or $connects.Count -ne 1) { throw "Expected native failover on session $sessionId" }

        # 相同参数重试时，首次结果未知的订单可能已入账，也可能尚未写入。
        foreach ($id in $requests.Keys) {
            if ($unknown.ContainsKey($id)) {
                Assert-TradingReply (Submit-TradingOrder $id) $id @('CREATED','DUPLICATE')
            }
            Assert-TradingReply (Submit-TradingOrder $id) $id DUPLICATE
        }
        $count+=80
        if ((Get-TradingStatus).count -ne $count) { throw "Unexpected ledger count after round $round" }
        Start-TradingProcess "$oldLeader"
        Wait-TradingCondition 'restarted member' {
            (Read-TradingData (Invoke-RestMethod "$(Get-TradingUrl "$oldLeader")/member/status" -Headers $admin -TimeoutSec 3)).id -eq $oldLeader
        }
        # 只有三个节点均已记录这一轮的新快照，才能继续停下一个 Leader。
        $ticket=Read-TradingData (Invoke-RestMethod "$url/cluster/snapshot" -Headers $admin -Method Post)
        if ($ticket.result -ne 'ACCEPTED') { throw 'Manual snapshot rejected' }
        Wait-TradingCondition 'snapshot on all members' { (Get-SnapshotFloor) -ge $ticket.position }
        Write-Host "PASS round=$round leader=$oldLeader->$current sessionId=$sessionId reconnects=0 unknown=$($unknown.Count) orders=$count"
    }
}

try {
    if ($Smoke) {
        $env:ADMIN_TOKEN=[guid]::NewGuid().ToString('N')
        $env:ORDER_TOKEN=[guid]::NewGuid().ToString('N')
    } else {
        & "$PSScriptRoot/local-tokens.ps1"
    }
    $orderKey=$env:ORDER_TOKEN
    if ($env:ADMIN_TOKEN.Length -lt 32 -or $orderKey.Length -lt 32 -or $orderKey -eq $env:ADMIN_TOKEN) {
        throw 'Set distinct ADMIN_TOKEN and ORDER_TOKEN, each at least 32 characters'
    }
    $admin=@{Authorization="Bearer $env:ADMIN_TOKEN"}
    foreach ($app in 'gateway','node') {
        if (!(Test-Path "$app/target/$app-1.0.0.jar")) { throw 'Build first with mvn clean verify' }
    }
    foreach ($profile in 'gateway','node-0','node-1','node-2','smoke') {
        if ($profile -eq 'smoke' -and !$Smoke) { continue }
        if (!(Test-Path "config/application-$profile.yaml")) { throw "Missing profile $profile" }
    }
    if ($Smoke) {
        New-Item -ItemType Directory -Path $root -Force | Out-Null
        Write-Host "Logs: $root/logs"
    }
    foreach ($i in 0..2) { Start-TradingProcess "$i" }
    Wait-TradingCondition 'three members' {
        foreach ($i in 0..2) {
            if ((Read-TradingData (Invoke-RestMethod "$(Get-TradingUrl "$i")/member/status" -Headers $admin -TimeoutSec 3)).id -ne $i) { return $false }
        }
        return $true
    }
    Start-TradingProcess gateway
    Wait-TradingCondition 'quorum' { (Get-TradingStatus).result -eq 'OK' }
    $leader=(Get-TradingStatus).leaderId
    $url=Get-TradingUrl gateway
    Write-Host "Leader $leader, gateway $url"
    if (!$Smoke) {
        Write-Host 'Ctrl+C to stop all four processes.'
        while ($true) {
            if ($processes.Values.HasExited -contains $true) { throw 'Process exited' }
            Start-Sleep -Seconds 1
        }
    }
    Add-Type -AssemblyName System.Net.Http
    $http=[Net.Http.HttpClient]::new()
    $http.DefaultRequestHeaders.Authorization=[Net.Http.Headers.AuthenticationHeaderValue]::new('Bearer',$orderKey)
    if ($Failover) { Test-TradingFailover; return }
    Invoke-RestMethod "$url/cluster/status?page=2&token=SECRET_TEST&page=3" -Headers $admin -TimeoutSec 5 | Out-Null
    Wait-TradingCondition 'GET query parameters in access.log' {
        Get-Content -Encoding UTF8 "$root/logs/gateway/access.log" | Where-Object {
            $_.Contains('|GET|/cluster/status|') -and $_.Contains('|page=2&token=******&page=3|false|') -and
            $_.Split('|')[16] -eq '31' -and !$_.Contains('SECRET_TEST')
        }
    }
    Assert-AccessLengths '/orders' 'hidden=1' $false '-|false' '-1|-1'
    Assert-AccessLengths '/orders/cancel' 'page=2&token=SECRET_TEST&page=3' $true 'page=2&token=******&page=3|false' '14|31'
    Assert-AccessLengths '/orders/cancel' ('q='+('x'*2050)) $false '-|true' '14|2052'
    Write-Host 'PASS access lengths, chunked request, hidden and truncated parameters'
    $malformed=Invoke-RestMethod "$url/orders/cancel" -Method Post -Headers @{Authorization="Bearer $orderKey"} -ContentType application/json -Body '{"orderId":INVALID_NUMBER}'
    if ($malformed.code -ne 99997) { throw 'Expected invalid JSON response' }
    Wait-TradingCondition 'JSON parse error with original message and stack trace' {
        $serverLog=Get-Content -Encoding UTF8 -Raw "$root/logs/gateway/server.log"
        $serverLog.Contains('Access JSON parse failed direction=request error=') -and
            $serverLog.Contains("Unrecognized token 'INVALID_NUMBER'") -and
            $serverLog.Contains('JsonLogBody.finish(')
    }
    $wrongMethod=$http.GetAsync("$url/orders").GetAwaiter().GetResult()
    try {
        $reply=$wrongMethod.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
        if ($wrongMethod.StatusCode -ne [Net.HttpStatusCode]::OK -or $reply.code -ne 99991) {
            throw 'Unsupported HTTP method must return HTTP 200 and code 99991'
        }
    } finally { $wrongMethod.Dispose() }
    $missing = Invoke-RestMethod "$url/cluster/status" -TimeoutSec 5
    if ($missing.code -ne 100001) { throw 'Missing token was not rejected' }
    $wrongMember = Invoke-RestMethod "$(Get-TradingUrl 0)/member/status" -Headers @{Authorization="Bearer $orderKey"} -TimeoutSec 5
    if ($wrongMember.code -ne 100001) { throw 'Node accepted order token' }
    foreach ($path in '/orders','/orders/cancel') {
        $wrongOrder = Invoke-RestMethod "$url$path" -Method Post -Headers $admin -ContentType application/json -Body '{}' -TimeoutSec 5
        if ($wrongOrder.code -ne 100001) { throw "Expected admin token rejection before validation on $path" }
    }
    $denied=$http.GetAsync("$url/cluster/status").Result
    try {
        $failure=$denied.Content.ReadAsStringAsync().Result | ConvertFrom-Json
        if ($denied.StatusCode -ne [Net.HttpStatusCode]::OK -or $failure.code -is [string] -or $failure.code -ne 100001) { throw 'Access check failed' }
    } finally { $denied.Dispose() }
    $invalid=$http.PostAsync("$url/orders",[Net.Http.StringContent]::new('{}',[Text.Encoding]::UTF8,'application/json'))
    $invalidReply=$invalid.Result.Content.ReadAsStringAsync().Result | ConvertFrom-Json
    if ($invalid.Result.StatusCode -ne [Net.HttpStatusCode]::OK -or $invalidReply.code -ne 100400) { throw 'Validation failed' }
    $invalid.Result.Dispose()
    $oversized=[Net.Http.StringContent]::new((' ' * 4096 + '{}'),[Text.Encoding]::UTF8,'application/json')
    $tooLarge=$http.PostAsync("$url/orders",$oversized).GetAwaiter().GetResult()
    try {
        $sizeError=$tooLarge.Content.ReadAsStringAsync().Result | ConvertFrom-Json
        if ($tooLarge.StatusCode -ne [Net.HttpStatusCode]::OK -or $sizeError.code -ne 99996 -or
            $null -ne $sizeError.data -or $sizeError.extendData.maxBytes -isnot [string] -or
            $sizeError.extendData.maxBytes -ne '4096') { throw 'Unexpected BizException response or extendData' }
    } finally { $tooLarge.Dispose(); $oversized.Dispose() }
    $check=[Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::Put,"$url/cluster/snapshot/auto")
    $check.Headers.Authorization=[Net.Http.Headers.AuthenticationHeaderValue]::new('Bearer',$env:ADMIN_TOKEN)
    $check.Content=[Net.Http.StringContent]::new('{}',[Text.Encoding]::UTF8,'application/json')
    $rejection=$http.SendAsync($check).GetAwaiter().GetResult()
    try {
        $details=$rejection.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
        if ($rejection.StatusCode -ne [Net.HttpStatusCode]::OK -or !$details.data.intervalSeconds -or $details.code -is [string] -or $details.code -ne 100400) {
            throw 'Missing intervalSeconds must return a field validation error'
        }
    } finally { $rejection.Dispose(); $check.Dispose() }
    $jobs=@{}
    foreach ($id in 1..64) { $jobs[$id]=Submit-TradingOrder $id }
    foreach ($id in 1..64) { Assert-TradingReply $jobs[$id] $id CREATED }
    Assert-TradingReply (Submit-TradingOrder 1) 1 DUPLICATE
    Assert-TradingReply (Submit-TradingOrder 1 11) 1 CONFLICT 20002
    Write-Host 'PASS access, invalid body, concurrent correlation and idempotency'
    Assert-Cancellation 1 CANCELLED
    Assert-Cancellation 1 ALREADY_CANCELLED
    $ticket=Invoke-RestMethod "$url/cluster/snapshot" -Headers $admin -Method Post
    if ($ticket.code -ne 0 -or $ticket.data.result -ne 'ACCEPTED') { throw 'Manual snapshot rejected' }
    Wait-TradingCondition 'manual recording' { (Get-SnapshotFloor) -ge $ticket.data.position }
    $prior=Get-SnapshotFloor
    Stop-TradingProcess "$leader"
    Wait-TradingCondition 'new leader' { (Get-TradingStatus).leaderId -ne $leader }
    Assert-TradingReply (Submit-TradingOrder 65) 65 CREATED
    Start-Sleep -Seconds 12
    Start-TradingProcess "$leader"
    Wait-TradingCondition 'catchup' {
        Select-String -Path "$root/logs/node-$leader/server.log" -Pattern 'Restored orders=64' -Quiet
    }
    Read-TradingData (Invoke-RestMethod "$url/cluster/snapshot/auto" -Method Put -Headers $admin -ContentType application/json `
        -Body '{"intervalSeconds":3}') | Out-Null
    Stop-TradingProcess gateway
    Wait-TradingCondition 'autonomous snapshot' { (Get-SnapshotFloor) -gt $prior }
    Write-Host 'PASS failover, catchup, automatic snapshot without gateway'
    Start-TradingProcess gateway
    Wait-TradingCondition 'reconnect' { (Get-TradingStatus).count -eq 65 }
    $url=Get-TradingUrl gateway
    Read-TradingData (Invoke-RestMethod "$url/cluster/snapshot/auto" -Method Put -Headers $admin -ContentType application/json `
        -Body '{"intervalSeconds":0}') | Out-Null
    Assert-TradingReply (Submit-TradingOrder 66) 66 CREATED
    Assert-Cancellation 66 CANCELLED
    foreach ($key in @($processes.Keys)) { Stop-TradingProcess $key }
    Start-Sleep -Seconds 12
    foreach ($i in 0..2) { Start-TradingProcess "$i" }
    Start-TradingProcess gateway
    Wait-TradingCondition 'replay' { (Get-TradingStatus).count -eq 66 }
    if ((Get-TradingStatus).intervalSeconds -ne 0) { throw 'Lost timer configuration' }
    foreach ($i in 0..2) {
        if (!(Select-String -Path "$root/logs/node-$i/server.log" -Pattern 'Restored orders=65' -Quiet)) { throw "Member $i did not restore" }
    }
    Assert-Cancellation 1 ALREADY_CANCELLED
    Assert-Cancellation 66 ALREADY_CANCELLED
    Assert-TradingReply (Submit-TradingOrder 66) 66 ALREADY_CANCELLED
    Write-Host 'PASS cancellation via snapshot and replay'
    Write-Host 'PASS restore 65 + replay 1 on cold restart, interval and deduplication'
} finally {
    foreach ($key in @($processes.Keys)) { Stop-TradingProcess $key }
    if ($http) { $http.Dispose() }
    $env:ADMIN_TOKEN=$originalAdmin
    $env:ORDER_TOKEN=$originalOrder
    Pop-Location
}
