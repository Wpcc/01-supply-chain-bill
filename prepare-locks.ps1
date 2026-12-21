# Only for the local demo instance started by mysql-demo.ps1.
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
$old=$env:MYSQL_PWD
try {
    $env:MYSQL_PWD=Get-Content .mysql-demo/admin
    $options=@('--no-defaults','--host=127.0.0.1','--port=13306','--user=root','--database=draft_store','--batch','--skip-column-names')
    $actual=mysql.exe @options -e 'SELECT @@datadir'
    if ($LASTEXITCODE -or (Resolve-Path ($actual.Replace('\\','\').TrimEnd('\','/'))).Path -ne (Resolve-Path .mysql-demo/data).Path) {
        throw 'Unexpected database directory'
    }
    if (!(Test-Path .mysql-demo/writer)) {
        ([guid]::NewGuid().ToString('N')+'Z!4') | Set-Content .mysql-demo/writer -Encoding ascii
    }
    $pw=Get-Content .mysql-demo/writer
    if ($pw -notmatch '^[a-f0-9]{32}Z!4$') { throw 'Invalid demo credential file' }
    $ddl=Get-Content draft-store/src/main/resources/locks.sql -Raw
    @"
$ddl
CREATE USER IF NOT EXISTS 'draft_writer'@'localhost' IDENTIFIED BY '$pw';
GRANT SELECT, UPDATE(status,version) ON draft_store.bill_inventory TO 'draft_writer'@'localhost';
GRANT SELECT, INSERT, UPDATE(state,released_at) ON draft_store.inventory_lock TO 'draft_writer'@'localhost';
GRANT SELECT, INSERT ON draft_store.inventory_flow TO 'draft_writer'@'localhost';
"@ | mysql.exe @options
    if ($LASTEXITCODE) { throw 'Could not install reservation tables' }
} finally {
    $env:MYSQL_PWD=$old
    Pop-Location
}