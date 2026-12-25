#requires -Version 7.0
param([Parameter(Mandatory)][guid]$ApplyNo,
      [Parameter(Mandatory)][ValidateSet('FUNDED','FAILED')][string]$Outcome,
      [switch]$DropNotification)
$ErrorActionPreference='Stop'
$config=@{}
foreach($line in Get-Content "$PSScriptRoot/.env"){
    if($line -match '^\s*(MYSQL_USERNAME|MYSQL_PASSWORD)\s*=(.*)$'){
        $config[$Matches[1]]=$Matches[2].Trim().Trim('"',"'")
    }
}
if(!$config.MYSQL_USERNAME -or !$config.MYSQL_PASSWORD){throw 'Missing local MySQL configuration'}
$Outcome=$Outcome.ToUpperInvariant()
$delivery=if($DropNotification){'DROPPED'}else{'PENDING'}
# The bank has one immutable result per acceptance. Only the local demo enterprise is eligible.
$sql=@"
USE draft_thirdparty;
INSERT INTO bank_payout(acceptance,receipt,outcome,paid,delivery)
SELECT acceptance,UUID(),'$Outcome',IF('$Outcome'='FUNDED',proceeds,0),'$delivery'
FROM discount_intake WHERE tenant=901 AND enterprise=90101 AND application='$ApplyNo'
ON DUPLICATE KEY UPDATE receipt=bank_payout.receipt;
SELECT p.outcome,p.receipt,p.paid,p.delivery FROM bank_payout p
JOIN discount_intake b USING(acceptance)
WHERE b.tenant=901 AND b.enterprise=90101 AND b.application='$ApplyNo';
"@
$old=$env:MYSQL_PWD
try {
    $env:MYSQL_PWD=$config.MYSQL_PASSWORD
    $row=$sql | mysql.exe --no-defaults --host=127.0.0.1 --port=3306 "--user=$($config.MYSQL_USERNAME)" -N -B
    if($LASTEXITCODE -or !$row){throw 'Missing local bank acceptance or MySQL failure'}
    $values=$row -split "`t"
    if($values[0] -ne $Outcome){throw 'Conflicting outcome, original bank result preserved'}
    [pscustomobject]@{outcome=$values[0];receipt=$values[1];paid=$values[2];delivery=$values[3]}
} finally { $env:MYSQL_PWD=$old }