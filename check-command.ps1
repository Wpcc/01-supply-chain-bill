#requires -Version 7.0
param([Parameter(Mandatory)][guid]$ApplyNo,[int]$Port=8081)
$ErrorActionPreference='Stop'
$url="http://127.0.0.1:$Port/api/trust/transfers/$ApplyNo/commands"
foreach($case in 'alice 404','invalid 403','trust-demo 200'){
    $user,$expected=$case.Split(' ')
    $r=Invoke-WebRequest $url -Headers @{'X-Demo-User'=$user} -SkipHttpErrorCheck
    if([int]$r.StatusCode -ne [int]$expected){throw "$user expected $expected got $($r.StatusCode)"}
    if($expected -eq '200'){
        $body=$r.Content | ConvertFrom-Json
        if($body.applyNo -ne $ApplyNo.ToString() -or $body.status -ne 'PENDING_COMMAND' -or
           $null -eq $body.items -or $body.items.Count -ne 0 -or !$body.traceId -or
           $r.Headers['X-Trace-Id'] -notcontains $body.traceId){throw 'Expected a pending application without commands'}
        foreach($service in 'business','command'){
            if(!(Select-String -SimpleMatch $body.traceId "$PSScriptRoot/logs/draft-$service.log" -Quiet)){
                throw "Trace missing in $service"
            }
        }
        Write-Host "traceId=$($body.traceId)"
    }
    Write-Host "PASS $user HTTP $expected"
}
