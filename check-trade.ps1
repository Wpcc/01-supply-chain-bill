#requires -Version 7.0
param([Parameter(Mandatory)][guid]$ApplyNo,[int]$Port=8081)
$ErrorActionPreference='Stop'
$base="http://127.0.0.1:$Port/api/discount"
$app="applications/$ApplyNo"
function Invoke-TradeDemo($path,$body=$null,$code=200,$user='trust-demo'){
    $options=@{Headers=@{'X-Demo-User'=$user};SkipHttpErrorCheck=$true}
    if($body -is [IO.FileInfo]){
        $options.Method='Post'
        $options.Form=@{file=$body}
    }elseif($null -ne $body){
        $options.Method='Post'
        $options.ContentType='application/json'
        $options.Body=($body|ConvertTo-Json -Compress)
    }
    $r=Invoke-WebRequest "$base/$path" @options
    if([int]$r.StatusCode -ne $code){throw "$path expected $code got $($r.StatusCode) $($r.Content)"}
    if($code -lt 300){return ($r.Content|ConvertFrom-Json)}
}
$order=Invoke-TradeDemo $app
if($order.status -ne 'APPROVED' -or $order.quote.bank -ne 'BANK01' -or $order.quote.ticket -ne 'DEMO802'){throw 'Use approved BANK01 DEMO802 only'}
$folder=New-Item -ItemType Directory -Force -Path "$PSScriptRoot/work/trade-check"
function New-TradeSample($filename,$base64){
    $path=Join-Path $folder.FullName $filename
    [IO.File]::WriteAllBytes($path,[Convert]::FromBase64String($base64))
    return Get-Item $path
}
$contract=New-TradeSample contract.png 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII='
$invoice=New-TradeSample invoice.png 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII='
$bad=New-TradeSample invalid.pdf 'VGhpcyBpcyBub3QgYSBQREY='
$hashes=@{contractHash=(Get-FileHash $contract).Hash.ToLowerInvariant();invoiceHash=(Get-FileHash $invoice).Hash.ToLowerInvariant()}
$files=Invoke-TradeDemo "$app/documents"
if(($files.CONTRACTHash -and $files.CONTRACTHash -ne $hashes.contractHash) -or ($files.INVOICEHash -and $files.INVOICEHash -ne $hashes.invoiceHash)){throw 'Existing non-test files'}
Invoke-TradeDemo "$app/documents" $null 404 alice
Invoke-TradeDemo "$app/documents/CONTRACT" $bad 400
$agreement='banks/BANK01/agreement'
$initial=Invoke-TradeDemo $agreement
if($initial.status -eq 'UNSIGNED'){Invoke-TradeDemo "$app/trade" $hashes 409}
Invoke-TradeDemo $agreement @{bank='BANK02'} 400
Invoke-TradeDemo $agreement @{bank='BANK01'} 403 alice
$sign=Invoke-TradeDemo $agreement @{bank='BANK01'}
if(!$sign.agreementNo -or (Invoke-TradeDemo $agreement @{bank='BANK01'}).agreementNo -ne $sign.agreementNo){throw 'Agreement mismatch'}
$null=Invoke-TradeDemo "$app/documents/CONTRACT" $contract
if(!$files.INVOICEHash){Invoke-TradeDemo "$app/trade" $hashes 409}
$null=Invoke-TradeDemo "$app/documents/INVOICE" $invoice
Invoke-TradeDemo "$app/trade" @{contractHash='stale';invoiceHash=$hashes.invoiceHash} 409
$download=Join-Path $folder.FullName 'download.bin'
Invoke-WebRequest "$base/$app/documents/CONTRACT" -Headers @{'X-Demo-User'='trust-demo'} -OutFile $download
if((Get-FileHash $download).Hash -ne $hashes.contractHash){throw 'Download mismatch'}
$result=Invoke-TradeDemo "$app/trade" $hashes
Invoke-TradeDemo "$app/documents/CONTRACT" $invoice 409
foreach($body in @($hashes,$null)){
    $again=Invoke-TradeDemo "$app/trade" $body
    if($again.status -ne 'UPLOADED' -or !$result.receipts.CONTRACT -or !$result.receipts.INVOICE -or
       $again.receipts.CONTRACT -ne $result.receipts.CONTRACT -or $again.receipts.INVOICE -ne $result.receipts.INVOICE){throw 'Receipt mismatch'}
}
Write-Host "PASS agreement=$($sign.status) applyNo=$ApplyNo documents=$($result.status)"