#requires -Version 7.0
param([Parameter(Mandatory)][guid[]]$ApplyNo,[int]$Port=8081,[int]$MockPort=18090,[int]$ReceiptPort=18091)
$ErrorActionPreference='Stop'
$token=if($env:DEMO_RECEIPT_TOKEN){$env:DEMO_RECEIPT_TOKEN}else{[IO.File]::ReadAllText("$PSScriptRoot/.env.receipt").Trim()}
$headers=@{'X-Demo-Token'=$token}
$owner=@{'X-Demo-User'='trust-demo'}
$expected=@{DEMO506='SUCCESS';DEMO507='FAILED';DEMO508='SUCCESS'}
function Test-Callback($payload,$code,$authorized=$true){
    $auth=@{'X-Trace-Id'=[guid]::NewGuid().ToString()}
    if($authorized){$auth['X-Demo-Token']=$token}
    $r=Invoke-WebRequest "http://127.0.0.1:$ReceiptPort/exchange/v1/receipts" -Method Post -Headers $auth -ContentType application/json -Body ($payload|ConvertTo-Json) -SkipHttpErrorCheck
    if($r.StatusCode -ne $code){throw "Callback expected $code, got $($r.StatusCode)"}
    if($code -eq 200 -and ($r.Content|ConvertFrom-Json).result -ne 'DUPLICATE'){throw 'Missing duplicate acknowledgement'}
}
foreach($no in $ApplyNo){
    $url="http://127.0.0.1:$Port/api/trust/transfers/$no/commands"
    $app=Invoke-RestMethod $url -Headers $owner
    if(!$app.items.Count -or $app.status -notin 'COMMAND_READY','PARTIAL_SUCCESS','SUCCESS','FAILED'){throw 'Missing command batch'}
    foreach($item in $app.items){
        $outcome=$expected[$item.ticket]
        if(!$outcome -or !$item.acceptanceNo){throw 'Expected accepted demo ticket'}
        $mock="http://127.0.0.1:$MockPort/mock/v1/transfers/$($item.commandNo)/receipts"
        $queued=Invoke-RestMethod "$mock/$outcome" -Method Post -Headers $headers
        if(!$queued.receiptNo){throw 'Missing receipt number'}
        $again=Invoke-RestMethod "$mock/$outcome" -Method Post -Headers $headers
        if($queued.receiptNo -ne $again.receiptNo){throw 'Unstable receipt number'}
        $other=if($outcome -eq 'SUCCESS'){'FAILED'}else{'SUCCESS'}
        $conflict=Invoke-WebRequest "$mock/$other" -Method Post -Headers $headers -SkipHttpErrorCheck
        if($conflict.StatusCode -ne 409){throw 'Mock changed outcome'}
        for($i=0;$i -lt 40;$i++){
            $row=(Invoke-RestMethod $url -Headers $owner).items | Where-Object commandNo -eq $item.commandNo
            if($row.status -eq $outcome){break}
            Start-Sleep 1
        }
        if($row.status -ne $outcome -or $row.receiptNo -ne $queued.receiptNo){throw 'Delivery not confirmed'}
        $body=@{requestId=$item.commandNo;acceptanceNo=$item.acceptanceNo;receiptNo=$row.receiptNo;billNo=$item.ticket;amountFen=([decimal]$item.amount*100).ToString('0');outcome=$outcome}
        Test-Callback $body 403 $false
        Test-Callback $body 200
        $body.outcome=$other
        Test-Callback $body 409
        $body.outcome=$outcome
        $body.amountFen='1'
        Test-Callback $body 409
        Write-Host "PASS $($item.ticket) $outcome receiptNo=$($row.receiptNo) replay, conflicts and access"
    }
}
