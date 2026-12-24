#requires -Version 7.0
param([Parameter(Mandatory)][guid]$Pair,[Parameter(Mandatory)][guid]$Single,
      [int]$Port=8081,[switch]$StoreOffline)
$ErrorActionPreference='Stop'
$base="http://127.0.0.1:$Port/api"
$owner=@{'X-Demo-User'='trust-demo'}
function Invoke-ReturnDemo($path,$user,$body,$code){
    $argsForRequest=@{Headers=@{'X-Demo-User'=$user};SkipHttpErrorCheck=$true}
    if($null -ne $body){
        $argsForRequest.Method='Post'
        $argsForRequest.ContentType='application/json; charset=utf-8'
        $argsForRequest.Body=($body|ConvertTo-Json)
    }
    $r=Invoke-WebRequest "$base/trust/returns$path" @argsForRequest
    if([int]$r.StatusCode -ne $code){throw "$path expected $code got $($r.StatusCode) $($r.Content)"}
    if($code -lt 300){return ($r.Content|ConvertFrom-Json)}
}
$bad=@{requestId='RETURN-FAILED-507';applyNo=$Pair;ticket='DEMO507'}
$null=Invoke-ReturnDemo '' trustee-demo $bad 409
$null=Invoke-ReturnDemo '' trust-demo $bad 403
foreach($ticket in 'DEMO506','DEMO508'){
    $sign=$ticket -eq 'DEMO506'
    $source=if($sign){$Pair}else{$Single}
    $amount=if($sign){31000}else{53000}
    $form=@{requestId="OUT-$source".ToUpperInvariant();applyNo=$source;ticket=$ticket}
    $offer=Invoke-ReturnDemo '' trustee-demo $form 200
    $id=$offer.returnNo
    if(!$id -or $offer.amount -ne $amount -or $offer.ticket -ne $ticket){throw 'Invalid offer'}
    if((Invoke-ReturnDemo '' trustee-demo $form 200).returnNo -ne $id){throw 'Duplicate offer'}
    if($offer.status -eq 'PENDING'){
        $pending=Invoke-ReturnDemo '' trust-demo $null 200
        if($pending.returnNo -notcontains $id){throw 'Missing pending offer'}
        $copy=$form.Clone()
        $copy.requestId="ALT-$source".ToUpperInvariant()
        $null=Invoke-ReturnDemo '' trustee-demo $copy 409
    }
    $null=Invoke-ReturnDemo "/$id" alice $null 404
    $decision=@{action=$(if($sign){'SIGN'}else{'REJECT'});opinion='07H demo'}
    $path="/$id/decision"
    $null=Invoke-ReturnDemo $path trustee-demo $decision 403
    $null=Invoke-ReturnDemo $path alice $decision 404
    $expect=if($StoreOffline -and $sign){202}else{200}
    $state=if($expect -eq 202){'SIGNING'}elseif($sign){'SIGNED'}else{'REJECTED'}
    foreach($i in 1,2){
        $reply=Invoke-ReturnDemo $path trust-demo $decision $expect
        if($reply.status -ne $state){throw "Expected $state got $($reply.status)"}
    }
    $decision.action=if($sign){'REJECT'}else{'SIGN'}
    $null=Invoke-ReturnDemo $path trust-demo $decision 409
    if((Invoke-ReturnDemo "/$id" trustee-demo $null 200).status -ne $state){throw 'Wrong trustee view'}
    if((Invoke-ReturnDemo '' trust-demo $null 200).returnNo -contains $id){throw 'Still pending'}
    if(!$StoreOffline){
        $stock=if($sign){'AVAILABLE'}else{'TRANSFERRED'}
        if((Invoke-RestMethod "$base/tickets/$ticket" -Headers $owner).status -ne $stock){throw "Expected $stock"}
        if($sign){
            $copy=$form.Clone()
            $copy.requestId="ALT-$source".ToUpperInvariant()
            $null=Invoke-ReturnDemo '' trustee-demo $copy 409
        }
    }
    Write-Host "PASS $ticket $id $state amount=$amount"
}
