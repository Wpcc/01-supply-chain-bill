#requires -Version 7.0
param([Parameter(Mandatory)][guid]$Pair,[Parameter(Mandatory)][guid]$Single,[int]$Port=8081)
$ErrorActionPreference='Stop'
$base="http://127.0.0.1:$Port/api"
$owner=@{'X-Demo-User'='trust-demo'}
function Test-Settlement($no,$status,$success,$failed,$tickets){
    $url="$base/trust/transfers/$no"
    $foreign=Invoke-WebRequest $url -Headers @{'X-Demo-User'='alice'} -SkipHttpErrorCheck
    if($foreign.StatusCode -ne 404){throw 'Scope failure'}
    for($i=0;$i -lt 60;$i++){
        $app=Invoke-RestMethod $url -Headers $owner
        if($app.status -eq $status){break}
        Start-Sleep 1
    }
    $s=$app.summary
    if($app.status -ne $status -or !$s -or $s.pendingCount -ne 0 -or $s.successCount -ne 1 -or
       $s.failedCount -ne ($tickets.Count-1) -or $s.successAmount -ne $success -or $s.failedAmount -ne $failed -or
       $app.totalAmount -ne ($success+$failed) -or $app.details.Count -ne $tickets.Count){throw "Incorrect totals $no $($app.status)"}
    $commands=(Invoke-RestMethod "$url/commands" -Headers $owner).items
    foreach($ticket in $tickets){
        $item=$app.details | Where-Object ticket -eq $ticket
        $command=$commands | Where-Object ticket -eq $ticket
        $expected=if($ticket -eq 'DEMO507'){'FAILED'}else{'SUCCESS'}
        $stock=if($expected -eq 'SUCCESS'){'TRANSFERRED'}else{'AVAILABLE'}
        if(!$item.receiptNo -or $item.outcome -ne $expected -or $command.status -ne $expected -or
           $command.receiptNo -ne $item.receiptNo -or $command.commandNo -ne $item.commandNo){throw "Receipt mismatch $ticket"}
        if((Invoke-RestMethod "$base/tickets/$ticket" -Headers $owner).status -ne $stock){throw "Inventory mismatch $ticket"}
    }
    Write-Host "PASS $no $status success=$success failed=$failed"
}
Test-Settlement $Pair PARTIAL_SUCCESS 31000 42000 @('DEMO506','DEMO507')
Test-Settlement $Single SUCCESS 53000 0 @('DEMO508')
