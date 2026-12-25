#requires -Version 7.0
param([ValidateRange(0,86400)][int]$IntervalSeconds=0)
$ErrorActionPreference='Stop'
$config=@{}
foreach($line in Get-Content "$PSScriptRoot/.env"){
    if($line -match '^\s*(MYSQL_USERNAME|MYSQL_PASSWORD)\s*=(.*)$'){
        $config[$Matches[1]]=$Matches[2].Trim().Trim('"',"'")
    }
}
if(!$config.MYSQL_USERNAME -or !$config.MYSQL_PASSWORD){throw 'Missing local MySQL configuration'}
$sql=Get-Content "$PSScriptRoot/database/08g-reconcile.sql" -Raw
$logDir=New-Item -ItemType Directory -Force "$PSScriptRoot/logs"
do {
    $old=$env:MYSQL_PWD
    try {
        $env:MYSQL_PWD=$config.MYSQL_PASSWORD
        $rows=@($sql | mysql.exe --no-defaults --host=127.0.0.1 --port=3306 "--user=$($config.MYSQL_USERNAME)" -N -B)
        if($LASTEXITCODE){throw 'Reconciliation query failed'}
    } finally { $env:MYSQL_PWD=$old }
    $date=Get-Date -Format 'yyyy-MM-dd'
    $stamp=Get-Date -Format o
    $issues=@($rows | Where-Object {($_ -split "`t")[-1] -notin 'OK','PENDING'})
    $pending=@($rows | Where-Object {($_ -split "`t")[-1] -eq 'PENDING'})
    $summary="$stamp rows=$($rows.Count) pending=$($pending.Count) issues=$($issues.Count)"
    $summary
    $issues
    @($summary)+$issues | Add-Content (Join-Path $logDir "discount-reconcile-$date.log")
    if(!$IntervalSeconds){
        if($issues.Count){throw 'Reconciliation requires review'}
        break
    }
    Start-Sleep $IntervalSeconds
} while($true)