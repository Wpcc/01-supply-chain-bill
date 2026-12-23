#requires -Version 7.0
param([Parameter(Mandatory)][ValidatePattern('^[A-F0-9]{12}$')][string]$Run)
$ErrorActionPreference='Stop'
$dir=Join-Path $PSScriptRoot "logs/06G-$Run"
$records=foreach($log in Get-ChildItem $dir -Filter '*.log'){
    foreach($hit in Select-String -Path $log.FullName -Pattern 'traceId=([0-9a-f-]{36}) applyNo=([0-9a-f-]{36}) (.*)$'){
        $fields=$hit.Matches[0].Groups
        [pscustomobject]@{service=$log.Name.Split('-')[0];trace=$fields[1].Value;order=$fields[2].Value;event=$fields[3].Value}
    }
}
$orders=@($records | Where-Object event -like 'status=PENDING_APPROVAL*' | Group-Object order)
if($orders.Count -ne 5){throw "Expected five applications, got $($orders.Count)"}
$recovered=0
foreach($group in $orders){
    $rows=$records | Where-Object order -eq $group.Name
    $phases=@{}
    foreach($attempt in $rows | Group-Object trace){
        $events=$attempt.Group
        if(($events.service | Sort-Object -Unique).Count -ne 3){continue}
        if($events.event -match '^release=false result=LOCKED' -and $events.event -match '^instanceId=' -and
           $events.event -match '^status=PENDING_APPROVAL'){$phases.start=$attempt.Name}
        if($events.event -match '^release=true result=RELEASED' -and $events.event -match '^(taskId=.* end=|cancelled=)' -and
           $events.event -match '^status=(REJECTED|RETURNED|WITHDRAWN)'){$phases.finish=$attempt.Name}
    }
    if(!$phases.start -or !$phases.finish){throw "Incomplete trace for $($group.Name)"}
    $failures=@($rows | Where-Object event -like 'awaiting reconciliation*')
    if($failures.Count){$recovered++}
    Write-Host "applyNo=$($group.Name) submit=$($phases.start) finish=$($phases.finish) failures=$($failures.Count)"
}
if($recovered -ne 2){throw "Expected two recovered applications, got $recovered"}
Write-Host 'PASS five cross-service traces and two recoveries'
