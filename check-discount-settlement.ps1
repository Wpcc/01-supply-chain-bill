#requires -Version 7.0
param([Parameter(Mandatory)][guid]$ApplyNo,[int]$Port=8081,[switch]$StoreOffline)
$ErrorActionPreference='Stop'
$base="http://127.0.0.1:$Port/api/discount/applications/$ApplyNo"
$owner=@{'X-Demo-User'='trust-demo'}
$funding=Invoke-RestMethod "$base/bank/funding" -Headers $owner
if($funding.status -notin 'FUNDED','FAILED'){throw 'Missing funding result'}
$path="$base/settlement"
foreach($method in 'Get','Post'){
    $url=if($method -eq 'Post'){"$path/retry"}else{$path}
    $other=Invoke-WebRequest $url -Method $method -Headers @{'X-Demo-User'='alice'} -SkipHttpErrorCheck
    if($other.StatusCode -ne 404){throw 'Tenant isolation failed'}
}
$expected=if($funding.status -eq 'FUNDED'){'DISCOUNTED'}else{'RELEASED'}
for($i=0;$i -lt 40;$i++){
    $result=Invoke-RestMethod $path -Headers $owner
    if($StoreOffline -and $result.state -eq 'PENDING' -and $result.lastError -eq 'RETRY_REQUIRED'){
        Write-Host "PASS offline pending attempts=$($result.attempts)"
        return
    }
    if($result.state -notin 'PENDING','WAITING'){break}
    Start-Sleep 2
}
if($StoreOffline){throw 'Use a fresh unposted application for the outage scenario'}
if($result.state -ne $expected -or $result.receipt -ne $funding.receipt){throw ($result|ConvertTo-Json)}
$again=Invoke-RestMethod "$path/retry" -Method Post -Headers $owner
if($again.state -ne $expected -or $again.attempts -ne $result.attempts -or $again.postedAt -ne $result.postedAt){throw 'Replay changed posting'}
Write-Host "PASS $ApplyNo status=$expected receipt=$($result.receipt) attempts=$($result.attempts)"