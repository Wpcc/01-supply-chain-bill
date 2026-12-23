#requires -Version 7.0
param([int]$Port=8081)
$ErrorActionPreference='Stop'
$base="http://127.0.0.1:$Port/api"
$owner=@{'X-Demo-User'='trust-demo'}
$reviewer=@{'X-Demo-User'='reviewer-901-90101'}
$form=@{requestId='COMMAND-07B-508';businessDate=(Get-Date -Format yyyy-MM-dd);trustee='Demo Trustee';tickets=@('DEMO508')} | ConvertTo-Json
$app=Invoke-RestMethod "$base/trust/transfers" -Method Post -Body $form -ContentType application/json -Headers $owner
Write-Host "applyNo=$($app.applyNo)"
if($app.status -notin 'PENDING_APPROVAL','COMMAND_READY'){throw 'Unexpected submission state'}
$url="$base/reviews/tasks/$($app.taskId)/decision"
foreach($attempt in 1,2){
    $result=Invoke-RestMethod $url -Method Post -ContentType application/json -Headers $reviewer -Body '{"action":"APPROVE","opinion":"07B"}'
    if($result.status -ne 'COMMAND_READY'){throw "Expected COMMAND_READY, got $($result.status)"}
    & "$PSScriptRoot/check-command.ps1" -ApplyNo $app.applyNo -Port $Port
    $row=Invoke-RestMethod "$base/trust/transfers/$($app.applyNo)/commands" -Headers $owner
    if($attempt -eq 2 -and $id -ne $row.items[0].commandNo){throw 'Duplicate approval changed command number'}
    $id=$row.items[0].commandNo
}
if((Invoke-RestMethod "$base/tickets/DEMO508" -Headers $owner).status -ne 'LOCKED'){throw 'Ticket was released'}
Write-Host 'PASS approval, replay and retained lock'
