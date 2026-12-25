#requires -Version 7.0
param([int]$Port=8081)
$ErrorActionPreference='Stop'
$base="http://127.0.0.1:$Port/api"
function Invoke-DiscountCheck($path,$body=$null,$code=200,$user='trust-demo'){
    $options=@{Headers=@{'X-Demo-User'=$user};SkipHttpErrorCheck=$true}
    if($null -ne $body){
        $options.Method='Post'
        $options.ContentType='application/json'
        $options.Body=$body
    }
    $r=Invoke-WebRequest "$base/$path" @options
    if([int]$r.StatusCode -ne $code){throw "$path expected $code got $($r.StatusCode) $($r.Content)"}
    if($code -lt 300){return $r.Content}
}
$banks=Invoke-DiscountCheck 'discount/banks' | ConvertFrom-Json
if($banks.Count -lt 2){throw 'Missing offers'}
$path='discount/quote?bank=BANK01&ticket=DEMO801'
Invoke-DiscountCheck $path $null 403 alice
$raw=Invoke-DiscountCheck $path
$q=$raw|ConvertFrom-Json
if($q.interest -ne [Math]::Round(([decimal]$q.amount*$q.annualBps*$q.days/3600000),2,[MidpointRounding]::AwayFromZero) -or $q.proceeds+$q.interest -ne $q.amount){throw 'Quote mismatch'}
$id=[guid]::NewGuid().ToString('N').ToUpperInvariant()
$payload='{"requestId":"'+$id+'","quote":'+$raw+'}'
$app='discount/applications'
Invoke-DiscountCheck $app ($payload -replace '"annualBps":\d+','"annualBps":0') 409
$a=Invoke-DiscountCheck $app $payload | ConvertFrom-Json
if($a.status -ne 'PENDING_REVIEW'){throw ($a|ConvertTo-Json)}
$detail="$app/$($a.applyNo)"
try {
    if((Invoke-DiscountCheck $app $payload|ConvertFrom-Json).applyNo -ne $a.applyNo){throw 'Replay mismatch'}
    Invoke-DiscountCheck $detail $null 404 alice
    Invoke-DiscountCheck $path $null 409
    Invoke-DiscountCheck 'tickets/DEMO801/lock' ('{"purpose":"TRUST","requestId":"T-'+$id+'"}') 409
} finally {
    $cancel=Invoke-DiscountCheck "$detail/cancel" '{}'|ConvertFrom-Json
    if($cancel.status -ne 'CANCELLED'){throw 'Cancel pending'}
}
if((Invoke-DiscountCheck "$detail/cancel" '{}'|ConvertFrom-Json).status -ne 'CANCELLED'){throw 'Cancel replay'}
if((Invoke-DiscountCheck $app $payload|ConvertFrom-Json).status -ne 'CANCELLED'){throw 'Old application reopened'}
$null=Invoke-DiscountCheck $path
Write-Host "PASS applyNo=$($a.applyNo) interest=$($q.interest) proceeds=$($q.proceeds) CANCELLED"