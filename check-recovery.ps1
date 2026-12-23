#requires -Version 7.0
# Run in a fresh pwsh process against local demo databases, with other demo services stopped.
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$run=[guid]::NewGuid().ToString('N').Substring(0,12).ToUpperInvariant()
$dir=New-Item -ItemType Directory -Path "logs/06G-$run" -Force
Write-Host "run=$run logs=$($dir.FullName)"
$env:WORKFLOW_PORT='20896'
$env:STORE_PORT='20897'
$env:SERVER_PORT='18096'
$env:DUBBO_REGISTRY_GROUP="TRUST_$run"
$base='http://127.0.0.1:18096/api'
$owner=@{'X-Demo-User'='trust-demo'}
$reviewer=@{'X-Demo-User'='reviewer-901-90101'}
$services=@{}
$client=[Net.Http.HttpClient]::new()
$client.Timeout=[timespan]::FromSeconds(30)

function Start-TestService($name){
    $file=Join-Path $dir "$name-$([DateTime]::Now.Ticks)"
    $p=Start-Process -WindowStyle Hidden -PassThru (Get-Process -Id $PID).Path -ArgumentList "-NoProfile -File demo.ps1 $name" -RedirectStandardOutput "$file.log" -RedirectStandardError "$file-err.log"
    $services[$name]=$p
    for($i=0;$i -lt 120;$i++){
        Start-Sleep 1
        if($p.HasExited){throw "$name failed, see $file.log"}
        if(Select-String -Path "$file.log" -Pattern "Started ${name}Application" -Quiet){return}
    }
    throw "$name startup timeout"
}

function Stop-TestService($name){
    $p=$services[$name]
    if($p -and !$p.HasExited){
        Get-CimInstance Win32_Process -Filter "ParentProcessId=$($p.Id) AND Name='java.exe'" |
            Where-Object CommandLine -like "*draft-$name-0.4.0.jar*" |
            ForEach-Object {Stop-Process -Id $_.ProcessId -ErrorAction SilentlyContinue}
        if(!$p.WaitForExit(10000)){throw "Could not stop test $name"}
    }
}

function Send-Action($action){
    $withdraw=$action -eq 'WITHDRAW'
    $url=if($withdraw){"$order/withdraw"}else{"$task/decision"}
    $req=[Net.Http.HttpRequestMessage]::new('POST',$url)
    $req.Headers.Add('X-Demo-User',$(if($withdraw){'trust-demo'}else{'reviewer-901-90101'}))
    if(!$withdraw){
        $body=@{action=$action;opinion='06G'} | ConvertTo-Json
        $req.Content=[Net.Http.StringContent]::new($body,[Text.Encoding]::UTF8,'application/json')
    }
    return $client.SendAsync($req)
}

function Wait-Result($pending){
    $r=$pending.GetAwaiter().GetResult()
    try {
        $code=[int]$r.StatusCode
        if($code -notin 200,202,409){throw "Unexpected HTTP $code"}
        return $code
    } finally {$r.Dispose()}
}

function Get-State {
    return (Invoke-RestMethod $order -Headers $owner).status
}

try {
    $busy=[Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
    foreach($port in 20880,20882,8081,20896,20897,18096){
        if($port -in $busy){throw "Port $port busy. Stop other demo services first."}
    }
    foreach($name in 'workflow','store','business'){Start-TestService $name}
    Start-Sleep 5
    foreach($case in 'withdraw','conflict','duplicate','workflow','store'){
        $body=@{requestId="G-$run-$case".ToUpperInvariant();trustee='Demo Trustee';businessDate=(Get-Date -Format yyyy-MM-dd);tickets=@('DEMO501','DEMO502')} | ConvertTo-Json
        $app=Invoke-RestMethod "$base/trust/transfers" -Method Post -Body $body -ContentType application/json -Headers $owner
        $order="$base/trust/transfers/$($app.applyNo)"
        $task="$base/reviews/tasks/$($app.taskId)"
        Write-Host "$case applyNo=$($app.applyNo)"
        if($app.status -ne 'PENDING_APPROVAL'){throw 'Expected pending review'}
        if($case -in 'workflow','store'){
            Stop-TestService $case
            try {
                $code=Wait-Result (Send-Action REJECT)
                if($code -ne 202 -or (Get-State) -ne 'DECIDING'){throw "Expected DECIDING, got HTTP $code"}
                if($case -eq 'store'){
                    $trail=Invoke-RestMethod $task -Headers $reviewer
                    if($trail.timeline.node -notcontains 'rejected'){throw 'Workflow did not finish before release'}
                } else {
                    foreach($ticket in 'DEMO501','DEMO502'){
                        if((Invoke-RestMethod "$base/tickets/$ticket" -Headers $owner).status -ne 'LOCKED'){throw 'Premature release'}
                    }
                }
            } finally {Start-TestService $case}
            $expected=@('REJECTED')
            Write-Host 'HTTP 202, waiting for scheduled recovery'
        } else {
            $other=switch($case){withdraw{'WITHDRAW'} conflict{'RETURN'} duplicate{'REJECT'}}
            $first=Send-Action REJECT
            $second=Send-Action $other
            $codes=@((Wait-Result $first),(Wait-Result $second)) | Sort-Object
            Write-Host "HTTP $codes"
            $wanted=if($case -eq 'duplicate'){'200 200'}else{'200 409'}
            if(($codes -join ' ') -ne $wanted){throw "Expected $wanted"}
            $expected=switch($case){withdraw{'WITHDRAWN','REJECTED'} conflict{'RETURNED','REJECTED'} duplicate{'REJECTED'}}
        }
        for($i=0;$i -lt 60;$i++){
            $state=Get-State
            if($state -in $expected){break}
            Start-Sleep 2
        }
        if($state -notin $expected){throw "Unexpected state $state"}
        $view=Invoke-RestMethod $task -Headers $reviewer
        if($view.timeline.node -notcontains $state){throw 'Wrong end event'}
        foreach($ticket in 'DEMO501','DEMO502'){
            if((Invoke-RestMethod "$base/tickets/$ticket" -Headers $owner).status -ne 'AVAILABLE'){throw "Still locked $ticket"}
        }
        Write-Host "PASS $case $state"
    }
} finally {
    $client.Dispose()
    foreach($name in 'business','store','workflow'){Stop-TestService $name}
}
