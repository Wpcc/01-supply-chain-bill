param([int]$Port = 18083)
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Net.Http
$http=[System.Net.Http.HttpClient]::new()
$base="http://127.0.0.1:$Port/api/tickets"
$prefix=[guid]::NewGuid().ToString('N').ToUpperInvariant()
function Send-Command($action,$ref,$purpose,$user='alice',$ticket='DEMO001') {
    $request=[System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::Post,"$base/$ticket/$action")
    $request.Headers.Add('X-Demo-User',$user)
    $json=@{requestId=$ref;purpose=$purpose} | ConvertTo-Json -Compress
    $request.Content=[System.Net.Http.StringContent]::new($json,[Text.Encoding]::UTF8,'application/json')
    return $http.SendAsync($request)
}
function Read-Result($task) {
    $response=$task.GetAwaiter().GetResult()
    $body=$response.Content.ReadAsStringAsync().Result | ConvertFrom-Json
    if (!$body.traceId) { throw "Unexpected response $body" }
    return "$([int]$response.StatusCode) $($body.status)"
}
function Assert-Result($task,$expected) {
    $got=Read-Result $task
    if ($got -ne $expected) {throw "Expected $expected, got $got"}
    Write-Host "PASS $got"
}
try {
    if (($http.GetStringAsync("$base/DEMO001").Result | ConvertFrom-Json).status -ne 'AVAILABLE') {
        throw 'DEMO001 must be available'
    }
    $refs=@("T$prefix","D$prefix")
    $kinds=@('TRUST','DISCOUNT')
    Write-Host "Run $prefix"
    # Dispatch both requests before awaiting either response.
    $a=Send-Command lock $refs[0] $kinds[0]
    $b=Send-Command lock $refs[1] $kinds[1]
    $results=@((Read-Result $a),(Read-Result $b))
    Write-Host "TRUST $($results[0]) DISCOUNT $($results[1])"
    if (($results | Sort-Object) -join ',' -ne '200 LOCKED,409 OCCUPIED') { throw 'Race failed' }
    $i=[array]::IndexOf($results,'200 LOCKED')
    $ref=$refs[$i]
    $kind=$kinds[$i]
    Assert-Result (Send-Command lock $ref $kind) '200 LOCKED'
    Assert-Result (Send-Command lock $ref $kinds[1-$i]) '409 KEY_CONFLICT'
    Assert-Result (Send-Command release $refs[1-$i] $kinds[1-$i]) '404 NOT_FOUND'
    Assert-Result (Send-Command release $ref $kind bob) '404 NOT_FOUND'
    Assert-Result (Send-Command release $ref $kind carol) '404 NOT_FOUND'
    Assert-Result (Send-Command release $ref $kind) '200 RELEASED'
    Assert-Result (Send-Command lock "N$prefix" TRUST) '200 LOCKED'
    Assert-Result (Send-Command release $ref $kind) '200 RELEASED'
    Assert-Result (Send-Command lock $ref $kind) '200 RELEASED'
    if (($http.GetStringAsync("$base/DEMO001").Result | ConvertFrom-Json).status -ne 'LOCKED') {throw 'Stale release'}
    Assert-Result (Send-Command release "N$prefix" TRUST) '200 RELEASED'
    if (($http.GetStringAsync("$base/DEMO001").Result | ConvertFrom-Json).status -ne 'AVAILABLE') {throw 'Release failed'}
} finally { $http.Dispose() }