#requires -Version 7.0
param([Parameter(Mandatory)][guid]$ApplyNo,[int]$Port=8081)
$ErrorActionPreference='Stop'
$url="http://127.0.0.1:$Port/api/trust/transfers/$ApplyNo/commands"
$owner=@{'X-Demo-User'='trust-demo'}
$app=Invoke-RestMethod ($url -replace '/commands$','') -Headers $owner
foreach($case in 'alice 404','invalid 403','trust-demo 200'){
    $user,$expected=$case.Split(' ')
    $r=Invoke-WebRequest $url -Headers @{'X-Demo-User'=$user} -SkipHttpErrorCheck
    if([int]$r.StatusCode -ne [int]$expected){throw "$user expected $expected got $($r.StatusCode)"}
    if($expected -eq '200'){
        $body=$r.Content | ConvertFrom-Json
        if($body.applyNo -ne $ApplyNo.ToString() -or $body.status -ne 'COMMAND_READY' -or
           $null -eq $body.items -or $body.items.Count -ne $app.details.Count -or !$body.items.Count -or !$body.traceId -or
           $r.Headers['X-Trace-Id'] -notcontains $body.traceId){throw 'Expected a prepared application'}
        $ids=@{}
        foreach($item in $body.items){
            $detail=@($app.details | Where-Object ticket -eq $item.ticket)
            if($detail.Count -ne 1 -or [decimal]$item.amount -ne $detail[0].amount -or
               $item.status -ne 'READY' -or !$item.commandNo -or $ids.ContainsKey($item.ticket) -or
               $ids.ContainsValue($item.commandNo)){throw 'Wrong command details'}
            $ids[$item.ticket]=$item.commandNo
            Write-Host "$($item.ticket) $($item.amount) $($item.commandNo)"
        }
        $again=Invoke-RestMethod $url -Headers $owner
        if($again.items.Count -ne $ids.Count){throw 'Wrong replay size'}
        foreach($item in $again.items){
            if($ids[$item.ticket] -ne $item.commandNo){throw 'Command number changed'}
        }
        foreach($service in 'business','command'){
            if(!(Select-String -SimpleMatch $body.traceId "$PSScriptRoot/logs/draft-$service.log" -Quiet)){
                throw "Trace missing in $service"
            }
        }
        Write-Host "traceId=$($body.traceId)"
    }
    Write-Host "PASS $user HTTP $expected"
}
