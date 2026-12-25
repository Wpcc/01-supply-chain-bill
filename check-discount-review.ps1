#requires -Version 7.0
param([int]$Port=8081)
# Reuse the 08A cancellation test and HTTP helper.
. "$PSScriptRoot/check-discount.ps1" -Port $Port
$reviewer='reviewer-901-90101'
Invoke-DiscountCheck "discount/tasks/$($a.taskId)/decision" '{"action":"APPROVE","opinion":"ok"}' 409 $reviewer
Invoke-DiscountCheck 'discount/tasks' $null 403
foreach($action in 'RETURN','REJECT','APPROVE'){
    $ticket=if($action -eq 'APPROVE'){'DEMO802'}else{'DEMO801'}
    $expected=@{RETURN='RETURNED';REJECT='REJECTED';APPROVE='APPROVED'}[$action]
    $pending=Invoke-DiscountCheck 'discount/tasks' $null 200 $reviewer | ConvertFrom-Json
    $done=Invoke-DiscountCheck 'discount/tasks?completed=true' $null 200 $reviewer | ConvertFrom-Json
    $order=$null
    if($action -eq 'APPROVE'){
        $order=@($pending)+@($done) | Where-Object requestId -eq 'CHECK-08B-APPROVE' | Select-Object -First 1
    }
    if(!$order){
        $quote=Invoke-DiscountCheck "discount/quote?bank=BANK01&ticket=$ticket"
        $key=if($action -eq 'APPROVE'){'CHECK-08B-APPROVE'}else{[guid]::NewGuid().ToString('N').ToUpperInvariant()}
        $order=Invoke-DiscountCheck $app ('{"requestId":"'+$key+'","quote":'+$quote+'}') | ConvertFrom-Json
    }
    if(!$order.taskId){throw ($order|ConvertTo-Json)}
    $task="discount/tasks/$($order.taskId)/decision"
    $decision='{"action":"'+$action+'","opinion":"checked"}'
    if($order.status -eq 'PENDING_REVIEW'){
        $list=Invoke-DiscountCheck 'discount/tasks' $null 200 $reviewer | ConvertFrom-Json
        if($list.taskId -notcontains $order.taskId){throw 'Missing task'}
    }
    Invoke-DiscountCheck $task $decision 403
    Invoke-DiscountCheck $task $decision 404 'reviewer-1-101'
    Invoke-DiscountCheck $task '{"action":"RETURN","opinion":" "}' 400 $reviewer
    foreach($attempt in 1,2){
        $result=Invoke-DiscountCheck $task $decision 200 $reviewer | ConvertFrom-Json
        if($result.status -ne $expected){throw ($result|ConvertTo-Json)}
    }
    Invoke-DiscountCheck $task '{"action":"RETURN","opinion":"changed"}' 409 $reviewer
    Invoke-DiscountCheck "$app/$($order.applyNo)/cancel" '{}' 409
    $history=Invoke-DiscountCheck 'discount/tasks?completed=true' $null 200 $reviewer|ConvertFrom-Json
    if($history.taskId -notcontains $order.taskId){throw 'Missing history'}
    $code=if($action -eq 'APPROVE'){409}else{200}
    $null=Invoke-DiscountCheck "discount/quote?bank=BANK01&ticket=$ticket" $null $code
    Write-Host "PASS $ticket $expected task=$($order.taskId) applyNo=$($order.applyNo)"
}