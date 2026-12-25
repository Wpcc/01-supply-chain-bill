#requires -Version 7.0
param([Parameter(Mandatory)][guid]$ApplyNo,[int]$Port=8081,[switch]$ExpectLostReply)
$ErrorActionPreference='Stop'
$base="http://127.0.0.1:$Port/api/discount/applications/$ApplyNo"
$owner=@{'X-Demo-User'='trust-demo'}
function Invoke-BankDemo($method,$user='trust-demo',$codes=@(200)){
    $r=Invoke-WebRequest "$base/bank" -Method $method -Headers @{'X-Demo-User'=$user} -SkipHttpErrorCheck
    if($r.StatusCode -notin $codes){throw "$method $($r.StatusCode) $($r.Content)"}
    if($r.StatusCode -lt 300){return ($r.Content|ConvertFrom-Json)}
}
$order=Invoke-RestMethod $base -Headers $owner
if($order.status -ne 'APPROVED' -or $order.quote.ticket -ne 'DEMO802' -or $order.quote.bank -ne 'BANK01'){throw 'Use approved DEMO802 only'}
Invoke-BankDemo Get alice 404
Invoke-BankDemo Post alice 404
$initial=Invoke-BankDemo Get
$first=Invoke-BankDemo Post trust-demo @(200,202)
Write-Host "First response $($first.status) instruction=$($first.instruction)"
if($ExpectLostReply -and $initial.status -eq 'NOT_SUBMITTED' -and $first.status -ne 'UNKNOWN'){throw 'Expected simulated lost response'}
if($first.status -eq 'UNKNOWN'){
    $repeat=Invoke-BankDemo Post trust-demo @(200,202)
    if($repeat.instruction -ne $first.instruction){throw 'Instruction changed'}
}
for($i=0;$i -lt 30;$i++){
    $result=Invoke-BankDemo Get
    if($result.status -ne 'UNKNOWN'){break}
    Start-Sleep 2
}
if($result.status -ne 'ACCEPTED' -or !$result.acceptance){throw ($result|ConvertTo-Json)}
$again=Invoke-BankDemo Post
if($again.instruction -ne $first.instruction -or $result.acceptance -ne $again.acceptance -or $again.attempts -ne $first.attempts){throw 'Duplicate send'}
if((Invoke-RestMethod "$base/credit" -Headers $owner).state -ne 'FROZEN'){throw 'Credit changed'}
Write-Host "PASS ACCEPTED $ApplyNo acceptance=$($again.acceptance) attempts=$($again.attempts) checks=$($again.checks)"