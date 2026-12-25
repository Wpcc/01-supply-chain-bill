#requires -Version 7.0
param([Parameter(Mandatory)][guid]$ApplyNo,[int]$Port=8081,
      [Parameter(Mandatory)][ValidateSet('FUNDED','FAILED')][string]$Outcome,[switch]$DropNotification)
$ErrorActionPreference='Stop'
$base="http://127.0.0.1:$Port/api/discount/applications/$ApplyNo"
$owner=@{'X-Demo-User'='trust-demo'}
$bank=Invoke-RestMethod "$base/bank" -Headers $owner
if($bank.status -ne 'ACCEPTED'){throw 'Missing acceptance'}
$path="$base/bank/funding"
$other=Invoke-WebRequest $path -Headers @{'X-Demo-User'='alice'} -SkipHttpErrorCheck
if($other.StatusCode -ne 404){throw 'Tenant isolation failed'}
$event=& "$PSScriptRoot/mock-payout.ps1" -ApplyNo $ApplyNo -Outcome $Outcome -DropNotification:$DropNotification
$repeat=& "$PSScriptRoot/mock-payout.ps1" -ApplyNo $ApplyNo -Outcome $Outcome -DropNotification:$DropNotification
if($event.receipt -ne $repeat.receipt){throw 'Duplicate payout'}
$expected=if($Outcome -eq 'FUNDED'){'USED'}else{'RELEASED'}
for($i=0;$i -lt 40;$i++){
    $r=Invoke-RestMethod $path -Headers $owner
    if($r.creditState -eq $expected){break}
    Start-Sleep 2
}
if($r.creditState -ne $expected -or $r.status -ne $Outcome -or $r.acceptance -ne $bank.acceptance -or
   $r.receipt -ne $event.receipt -or $r.paid -ne $event.paid){throw ($r|ConvertTo-Json)}
if((Invoke-RestMethod "$base/credit" -Headers $owner).state -ne $expected){throw 'Actual credit differs'}
if($event.delivery -eq 'DROPPED' -and $r.source -ne 'QUERY'){throw 'Expected recovery by query'}
Write-Host "PASS applyNo=$ApplyNo receipt=$($r.receipt) status=$($r.status) paid=$($r.paid) credit=$expected source=$($r.source)"