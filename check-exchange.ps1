#requires -Version 7.0
param([Parameter(Mandatory)][guid]$ApplyNo,[int]$Port=8081,[int]$MockPort=18090,[switch]$ExpectOffline)
$ErrorActionPreference='Stop'
$url="http://127.0.0.1:$Port/api/trust/transfers/$ApplyNo/commands"
$owner=@{'X-Demo-User'='trust-demo'}
$app=Invoke-RestMethod $url -Headers $owner
if($app.status -ne 'COMMAND_READY' -or !$app.items.Count){throw 'Expected prepared commands'}
function Invoke-DispatchCheck($path,$user,$expected){
    $r=Invoke-WebRequest "$url/$path/dispatch" -Method Post -Headers @{'X-Demo-User'=$user} -SkipHttpErrorCheck
    if([int]$r.StatusCode -ne $expected){throw "Expected $expected got $($r.StatusCode) $($r.Content)"}
    if($expected -lt 300){return ($r.Content | ConvertFrom-Json)}
}
Invoke-DispatchCheck $app.items[0].commandNo alice 404
Invoke-DispatchCheck $app.items[0].commandNo invalid 403
Invoke-DispatchCheck ([guid]::NewGuid()) trust-demo 404
foreach($item in $app.items){
    $id=$item.commandNo
    if($ExpectOffline){
        $pending=Invoke-DispatchCheck $id trust-demo 202
        if($pending.item.status -ne 'UNKNOWN' -or $pending.item.acceptanceNo){throw 'False acceptance'}
        Write-Host "PASS offline $id UNKNOWN"
        continue
    }
    if($item.status -eq 'UNKNOWN'){
        for($try=0;$try -lt 90;$try++){
            $current=(Invoke-RestMethod $url -Headers $owner).items | Where-Object commandNo -eq $id
            if($current.status -eq 'ACCEPTED'){break}
            if($current.recovery -eq 'MANUAL'){throw "Review required for $id"}
            Start-Sleep 2
        }
    }
    $reply=Invoke-DispatchCheck $id trust-demo 200
    $ack=$reply.item.acceptanceNo
    if(!$ack -or $reply.item.status -ne 'ACCEPTED' -or $reply.item.commandNo -ne $id){throw 'Missing acceptance'}
    if($item.status -eq 'READY'){
        foreach($service in 'business','command','shcpe','mock'){
            if(!(Select-String -SimpleMatch $reply.traceId "$PSScriptRoot/logs/draft-$service.log" -Quiet)){
                throw "Trace missing in $service"
            }
        }
    }
    $again=Invoke-DispatchCheck $id trust-demo 200
    if($again.item.acceptanceNo -ne $ack){throw 'Changed acceptance'}
    $mock="http://127.0.0.1:$MockPort/mock/v1/transfers"
    $headers=@{'X-Trace-Id'=[guid]::NewGuid().ToString()}
    $payload=@{requestId=$id;billNo=$item.ticket;amountFen=([decimal]$item.amount * 100).ToString('0')}
    $response=Invoke-WebRequest $mock -Method Post -Headers $headers -Body ($payload | ConvertTo-Json) -ContentType application/json
    if($response.StatusCode -ne 202 -or ($response.Content|ConvertFrom-Json).acceptanceNo -ne $ack){throw 'Mock replay failed'}
    $payload.amountFen=([decimal]$payload.amountFen + 1).ToString('0')
    $conflict=Invoke-WebRequest $mock -Method Post -Headers $headers -Body ($payload | ConvertTo-Json) -ContentType application/json -SkipHttpErrorCheck
    if($conflict.StatusCode -ne 409){throw 'Expected conflict for altered amount'}
    Write-Host "PASS $($item.ticket) acceptanceNo=$ack traceId=$($reply.traceId)"
}
