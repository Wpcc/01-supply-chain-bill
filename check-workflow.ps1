# PowerShell 7; writes only RPC-LAB instances in draft_workflow.
param([int]$Port=8081)
$ErrorActionPreference='Stop'
foreach($action in 'APPROVE','REJECT','RETURN'){
    $ref=[guid]::NewGuid().ToString('N').ToUpperInvariant()
    $url="http://127.0.0.1:$Port/api/lab/reviews/$ref"
    $start=Invoke-RestMethod "$url/START" -Method Post
    $again=Invoke-RestMethod "$url/START" -Method Post
    if($start.status -ne 'PENDING' -or !$start.taskId -or $again.taskId -ne $start.taskId){throw 'Duplicate start'}
    $done=Invoke-RestMethod "$url/$action" -Method Post
    $repeat=Invoke-RestMethod "$url/$action" -Method Post
    $other=if($action -eq 'APPROVE'){'REJECT'}else{'APPROVE'}
    $conflict=Invoke-WebRequest "$url/$other" -Method Post -SkipHttpErrorCheck
    $history=Invoke-RestMethod $url
    $end=@{APPROVE='approved';REJECT='rejected';RETURN='returned'}[$action]
    if($done.status -ne 'FINISHED' -or $repeat.end -ne $end -or $history.end -ne $end -or
       $start.instanceId -ne $history.instanceId -or $history.completedTasks -ne '1' -or $conflict.StatusCode -ne 409){
        throw "Invalid result for $ref"
    }
    Write-Output "PASS $action instance=$($history.instanceId) key=$($history.businessKey)"
}