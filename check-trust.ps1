# PowerShell 7. Only uses the trust-demo fixtures.
param([int]$Port=8081)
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
