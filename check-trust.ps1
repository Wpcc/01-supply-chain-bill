# PowerShell 7. Only uses the trust-demo fixtures.
param([int]$Port=8081,[switch]$PrepareCommand)
$ErrorActionPreference='Stop'
$base="http://127.0.0.1:$Port/api"
$headers=@{'X-Demo-User'='trust-demo'}
$key=[guid]::NewGuid().ToString('N').ToUpperInvariant()
$today=Get-Date -Format 'yyyy-MM-dd'
function Invoke-TrustTest($path,$method,$body,$status,$user='trust-demo'){
    $r=Invoke-WebRequest "$base/trust/transfers$path" -Method $method -Headers @{'X-Demo-User'=$user} -ContentType 'application/json' -Body $body -SkipHttpErrorCheck
    if([int]$r.StatusCode -ne $status){throw "Expected $status got $($r.StatusCode): $($r.Content)"}
    return ($r.Content | ConvertFrom-Json)
}
function New-TrustBody($ref,$numbers){
    return (@{requestId=$ref;trustee='Demo Trustee';businessDate=$today;tickets=$numbers} | ConvertTo-Json)
}
function Assert-Inventory($number,$expected){
    $row=Invoke-RestMethod "$base/tickets/$number" -Headers $headers
    if($row.status -ne $expected){throw "Unexpected inventory $number $($row.status)"}
}
$first=New-TrustBody $key @('DEMO502','DEMO501')
$preview=Invoke-TrustTest '/precheck' POST (@{businessDate=$today;tickets=@('DEMO502','DEMO501')} | ConvertTo-Json) 200
if($preview.status -ne 'OK' -or !$preview.traceId){throw 'Precheck failed'}
Assert-Inventory DEMO501 AVAILABLE
$foreign=Invoke-TrustTest '/precheck' POST $first 409 alice
if($foreign.reason -ne 'NOT_FOUND:DEMO501'){throw 'Precheck scope'}
$null=Invoke-TrustTest '/precheck' POST (New-TrustBody $key @('DEMO501','DEMO501')) 400
$app=Invoke-TrustTest '' POST $first 200
$no=$app.applyNo
Write-Host "applyNo=$no"
try {
    if ($app.status -ne 'PENDING_APPROVAL' -or $app.details.Count -ne 2 -or $app.totalAmount -ne 200000.50) {throw 'Wrong total or state'}
    if(!$app.instanceId -or !$app.taskId -or $app.reviewer -ne "reviewer-901-90101"){throw "Missing workflow link"}
    Write-Host "instanceId=$($app.instanceId) taskId=$($app.taskId)"
    $reviewer=@{'X-Demo-User'=$app.reviewer}
    $taskUrl="$base/reviews/tasks/$($app.taskId)"
    $todo=Invoke-RestMethod "$base/reviews/todo?page=1&size=100" -Headers $reviewer
    if($todo.items.taskId -notcontains $app.taskId){throw 'Missing todo'}
    $view=Invoke-RestMethod $taskUrl -Headers $reviewer
    if($view.application.applyNo -ne $no -or $view.timeline.node -notcontains 'review' -or
       $view.application.details.Count -ne 2){throw 'Wrong task detail'}
    foreach($who in 'reviewer-1-101','trust-demo'){
        $expected=if($who -eq 'trust-demo'){403}else{404}
        $denied=Invoke-WebRequest $taskUrl -Headers @{'X-Demo-User'=$who} -SkipHttpErrorCheck
        if($denied.StatusCode -ne $expected){throw 'Review access control failed'}
    }
    Write-Host 'PASS todo, details, timeline, reviewer scope'
    Assert-Inventory DEMO501 LOCKED
    Assert-Inventory DEMO502 LOCKED
    $again=Invoke-TrustTest '' POST (New-TrustBody $key @('DEMO501','DEMO502')) 200
    if($again.applyNo -ne $no -or $again.instanceId -ne $app.instanceId -or $again.taskId -ne $app.taskId){throw 'Duplicate order'}
    $null=Invoke-TrustTest '' POST (New-TrustBody $key @('DEMO503')) 409
    $null=Invoke-TrustTest "/$no" GET $null 404 alice
    $null=Invoke-TrustTest "/$no/withdraw" POST $null 404 bob
    $null=Invoke-TrustTest '' POST (New-TrustBody "D$key" @('DEMO503','DEMO503')) 400
    foreach($case in '502 OCCUPIED','504 MATURED','505 PLEDGED','999 NOT_FOUND'){
        $suffix,$reason=$case.Split(' ')
        $failed=Invoke-TrustTest '' POST (New-TrustBody "$suffix$key" @('DEMO503',"DEMO$suffix")) 409
        if($failed.status -ne 'REJECTED' -or $failed.applyNo -or $failed.reason -ne "${reason}:DEMO$suffix"){throw "Wrong reason $($failed.reason)"}
        Assert-Inventory DEMO503 AVAILABLE
        Write-Host "PASS $reason, DEMO503 available"
    }
} finally {
    $null=Invoke-TrustTest "/$no/withdraw" POST $null 200
}
$null=Invoke-TrustTest "/$no/withdraw" POST $null 200
$final=Invoke-TrustTest '' POST $first 200
if($final.status -ne 'WITHDRAWN'){throw 'Stale submit'}
Assert-Inventory DEMO501 AVAILABLE
Assert-Inventory DEMO502 AVAILABLE
Write-Host 'PASS submission, total, replay, scope, withdrawal and release'
foreach($box in 'todo','done'){
    $list=Invoke-RestMethod "$base/reviews/$box" -Headers $reviewer
    if($list.items.taskId -contains $app.taskId){throw "Withdrawal still in $box"}
}
$closed=Invoke-RestMethod $taskUrl -Headers $reviewer
if($closed.timeline.node -notcontains 'withdrawn'){throw 'Missing withdrawal history'}
Write-Host 'PASS withdrawn task excluded from both lists, history retained'

function Invoke-Decision($action,$opinion,$expected,$who=$app.reviewer){
    $body=@{action=$action;opinion=$opinion} | ConvertTo-Json
    $r=Invoke-WebRequest "$taskUrl/decision" -Method Post -Headers @{'X-Demo-User'=$who} -ContentType 'application/json; charset=utf-8' -Body $body -SkipHttpErrorCheck
    if([int]$r.StatusCode -ne $expected){throw "Decision expected $expected got $($r.StatusCode): $($r.Content)"}
    if($expected -eq 200){return ($r.Content | ConvertFrom-Json)}
}
Invoke-Decision REJECT late 409
$cases=@('REJECT REJECTED rejected','RETURN RETURNED returned')
if($PrepareCommand){$cases+='APPROVE PENDING_COMMAND approved'}
foreach($case in $cases){
    $action,$status,$end=$case.Split(' ')
    $approval=$action -eq 'APPROVE'
    $tickets=@('DEMO501','DEMO502')
    if($approval){$tickets=@('DEMO506','DEMO507')}
    $app=Invoke-TrustTest '' POST (New-TrustBody "$action$key" $tickets) 200
    $taskUrl="$base/reviews/tasks/$($app.taskId)"
    $no=$app.applyNo
    Write-Host "$action applyNo=$no taskId=$($app.taskId)"
    try {
        Invoke-Decision $action test 403 trust-demo
        Invoke-Decision $action test 404 reviewer-1-101
        Invoke-Decision INVALID test 400
        Invoke-Decision $action ' ' 400
        foreach($attempt in 1,2){
            $result=Invoke-Decision $action '复核意见' 200
            if($result.status -ne $status -or $result.opinion -ne '复核意见'){throw 'Wrong decision'}
        }
        Invoke-Decision $action changed 409
        $other=if($approval){'RETURN'}else{'APPROVE'}
        Invoke-Decision $other test 409
        $null=Invoke-TrustTest "/$no/withdraw" POST $null 409
        $done=Invoke-RestMethod "$base/reviews/done" -Headers $reviewer
        $view=Invoke-RestMethod $taskUrl -Headers $reviewer
        if($done.items.taskId -notcontains $app.taskId -or $view.timeline.node -notcontains $end -or
           $view.application.action -ne $action){throw 'Missing decision history'}
        $stock=if($approval){'LOCKED'}else{'AVAILABLE'}
        foreach($ticket in $tickets){Assert-Inventory $ticket $stock}
        Write-Host "PASS $status, replay, conflict, scope, history, $stock"
    } finally {
        if((Invoke-TrustTest "/$no" GET $null 200).status -eq 'PENDING_APPROVAL'){
            $null=Invoke-TrustTest "/$no/withdraw" POST $null 200
        }
    }
}
