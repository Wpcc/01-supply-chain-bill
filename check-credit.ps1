#requires -Version 7.0
param([Parameter(Mandatory)][guid]$ApplyNo,[int]$Port=8081)
$ErrorActionPreference='Stop'
$base="http://127.0.0.1:$Port/api/discount"
function Invoke-CreditDemo($path,$body=$null,$code=200,$user='trust-demo'){
    $options=@{Headers=@{'X-Demo-User'=$user};SkipHttpErrorCheck=$true}
    if($null -ne $body){
        $options.Method='Post'
        $options.ContentType='application/json'
        $options.Body=($body|ConvertTo-Json -Compress)
    }
    $r=Invoke-WebRequest "$base/$path" @options
    if([int]$r.StatusCode -ne $code){throw "$path expected $code got $($r.StatusCode) $($r.Content)"}
    if($code -lt 300){return ($r.Content|ConvertFrom-Json)}
}
$bank='banks/BANK01/credit'
$app="applications/$ApplyNo"
$order=Invoke-CreditDemo $app
if($order.status -ne 'APPROVED' -or $order.quote.bank -ne 'BANK01' -or $order.quote.ticket -ne 'DEMO802' -or $order.quote.amount -ne 80000){throw 'Use approved DEMO802 only'}
Invoke-CreditDemo $bank $null 404 alice
Invoke-CreditDemo "$app/credit" @{} 404 alice
$before=Invoke-CreditDemo $bank
$initial=Invoke-CreditDemo "$app/credit"
if($initial.state -notin 'NONE','FROZEN'){throw 'Application already settled'}
$delta=if($initial.state -eq 'NONE'){80000}else{0}
foreach($i in 1,2){
    $hold=Invoke-CreditDemo "$app/credit" @{}
    if($hold.state -ne 'FROZEN' -or [decimal]$hold.amount -ne 80000){throw 'Freeze failed'}
}
$after=Invoke-CreditDemo $bank
if([decimal]$after.available -ne ([decimal]$before.available-$delta) -or
   [decimal]$after.frozen -ne ([decimal]$before.frozen+$delta) -or
   [decimal]$after.total -ne ([decimal]$after.available+[decimal]$after.used+[decimal]$after.frozen)){throw 'Balance mismatch'}
$change=@{requestId='CHECK-08D-BELOW';revision=[long]$after.revision;total='0';expires='2099-01-01'}
Invoke-CreditDemo $bank $change 403
Invoke-CreditDemo $bank $change 409 'credit-admin-demo'
if((Invoke-CreditDemo $bank).revision -ne $after.revision){throw 'Rejected change modified balance'}
$flows=Invoke-CreditDemo "$bank/flows"
if(@($flows | Where-Object {$_.event -eq 'FROZEN' -and $_.reference -eq "$ApplyNo"}).Count -ne 1){throw 'Check reservation journal'}
Write-Host "PASS $ApplyNo total=$($after.total) frozen=$($after.frozen) used=$($after.used) available=$($after.available)"